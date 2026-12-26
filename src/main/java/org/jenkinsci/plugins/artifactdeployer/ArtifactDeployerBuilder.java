/**
 * The MIT License
 * Copyright (c) 2014 Gregory Boissinot and all contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.jenkinsci.plugins.artifactdeployer;

import hudson.Extension;
import hudson.FilePath;
import hudson.Launcher;
import hudson.model.*;
import hudson.model.listeners.RunListener;
import hudson.tasks.BuildStepDescriptor;
import hudson.tasks.Builder;
import hudson.util.FormValidation;
import java.io.IOException;
import java.io.Serializable;
import java.util.*;
import java.util.concurrent.locks.Lock;
import org.jenkinsci.plugins.artifactdeployer.service.ArtifactDeployerManager;
import org.jenkinsci.plugins.artifactdeployer.service.DeployedArtifactsActionManager;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerBuilder extends Builder implements Serializable {

    ArtifactDeployerEntry entry;

    @DataBoundConstructor
    public ArtifactDeployerBuilder(
            String includes,
            String basedir,
            String excludes,
            String remote,
            boolean flatten,
            boolean deleteRemote,
            boolean deleteRemoteArtifacts,
            boolean failNoFilesDeploy) {
        this.entry = new ArtifactDeployerEntry(
                includes, basedir, excludes, remote, flatten, deleteRemote, deleteRemoteArtifacts, failNoFilesDeploy);
    }

    public ArtifactDeployerBuilder() {}

    @Override
    public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
            throws InterruptedException, IOException {
        Lock lock = ArtifactDeployerManager.deploymentLock(build);
        lock.lockInterruptibly();
        try {
            return deployAndRecord(build, listener);
        } finally {
            lock.unlock();
        }
    }

    private boolean deployAndRecord(AbstractBuild<?, ?> build, BuildListener listener)
            throws InterruptedException, IOException {

        listener.getLogger().println("[ArtifactDeployer] - Starting deployment from the build step ...");
        DeployedArtifactsActionManager deployedArtifactsService = DeployedArtifactsActionManager.getInstance();
        ArtifactDeployerBuildAction artifactDeployerBuildActionAction =
                deployedArtifactsService.getOrCreateAction(build);
        Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts = new HashMap<Integer, List<ArtifactDeployerVO>>();
        Map<Integer, List<String>> createdDirectories = new HashMap<Integer, List<String>>();
        try {
            FilePath workspace = ArtifactDeployerManager.requireWorkspace(build.getWorkspace());
            processDeployment(build, listener, workspace, deployedArtifacts, createdDirectories);
        } catch (ArtifactDeployerException ae) {
            listener.getLogger().println("[ArtifactDeployer] - [ERROR] -  Failed to deploy. " + ae.getMessage());
            if (ae.getCause() != null) {
                listener.getLogger()
                        .println("[ArtifactDeployer] - [ERROR] - "
                                + ae.getCause().getMessage());
            }
            build.setResult(Result.FAILURE);
            // What was copied before the failure has to be deleted with the build too.
            recordDeployment(artifactDeployerBuildActionAction, build, deployedArtifacts, createdDirectories);
            return false;
        }

        recordDeployment(artifactDeployerBuildActionAction, build, deployedArtifacts, createdDirectories);
        listener.getLogger().println("[ArtifactDeployer] - Stopping deployment from the build step ...");

        return true;
    }

    private void recordDeployment(
            ArtifactDeployerBuildAction action,
            AbstractBuild<?, ?> build,
            Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts,
            Map<Integer, List<String>> createdDirectories) {
        action.setArtifactsInfo(build, deployedArtifacts);
        action.setCreatedDirectories(createdDirectories);
        action.recordBuilderEntriesToDelete(
                entry.isDeleteRemoteArtifacts() && deployedArtifacts.containsKey(entry.getUniqueId())
                        ? List.of(entry.getUniqueId())
                        : List.of());
    }

    private void processDeployment(
            final AbstractBuild<?, ?> build,
            final BuildListener listener,
            FilePath workspace,
            Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts,
            Map<Integer, List<String>> createdDirectories)
            throws IOException, InterruptedException {

        int numberOfCurrentDeployedArtifacts = DeployedArtifactsActionManager.getInstance()
                .getOrCreateAction(build)
                .getDeployedArtifactsCount();
        ArtifactDeployerSupport.deploy(
                build,
                listener,
                workspace,
                entry,
                numberOfCurrentDeployedArtifacts,
                deployedArtifacts,
                createdDirectories);
    }

    boolean isFailNoFilesDeploy(List<ArtifactDeployerVO> results, ArtifactDeployerEntry entry) {
        return ArtifactDeployerSupport.isFailNoFilesDeploy(results, entry);
    }

    String printConfiguration(String includes, String excludes, String basedir, String outputPath) {
        return ArtifactDeployerSupport.printConfiguration(includes, excludes, basedir, outputPath);
    }

    @SuppressWarnings("unused")
    public ArtifactDeployerEntry getEntry() {
        return entry;
    }

    private void setEntry(ArtifactDeployerEntry entry) {
        this.entry = entry;
    }

    @Extension
    @SuppressWarnings("unused")
    public static final class DeleteRemoteArtifactFromBuilder extends RunListener<AbstractBuild> {

        @Override
        public void onDeleted(AbstractBuild build) {
            ArtifactDeployerBuildAction artifactDeployerBuildAction =
                    build.getAction(ArtifactDeployerBuildAction.class);
            if (artifactDeployerBuildAction == null) {
                return;
            }
            // The build knows what it deployed, wherever the step was configured (for instance wrapped by Conditional
            // BuildStep). Builds saved by older versions did not record it, so they still use the job configuration.
            Collection<Integer> entriesToDelete = artifactDeployerBuildAction.getBuilderEntriesToDelete();
            if (entriesToDelete == null) {
                entriesToDelete = entriesToDeleteFromTheJob(build);
            }

            new ArtifactDeployerManager().deleteDeployedEntries(build, artifactDeployerBuildAction, entriesToDelete);
        }

        /** The steps that ask for deletion in the current configuration of the job: only the top-level ones. */
        private static List<Integer> entriesToDeleteFromTheJob(AbstractBuild build) {
            List<Integer> entryIds = new ArrayList<Integer>();
            if (!(build.getProject() instanceof FreeStyleProject)) {
                return entryIds;
            }
            FreeStyleProject freeStyleProject = (FreeStyleProject) build.getProject();
            for (Builder builder : freeStyleProject.getBuildersList()) {
                if (DescriptorImpl.DISPLAY_NAME.equals(builder.getDescriptor().getDisplayName())) {
                    ArtifactDeployerEntry entry = ((ArtifactDeployerBuilder) builder).getEntry();
                    if (entry.isDeleteRemoteArtifacts()) {
                        entryIds.add(entry.getUniqueId());
                    }
                }
            }
            return entryIds;
        }
    }

    @Extension
    @SuppressWarnings("unused")
    public static final class DescriptorImpl extends BuildStepDescriptor<Builder> {

        public static final String DISPLAY_NAME = Messages.depployerartifact_displayName();

        @Override
        public boolean isApplicable(Class<? extends AbstractProject> jobType) {
            return FreeStyleProject.class.isAssignableFrom(jobType);
        }

        @Override
        public String getDisplayName() {
            return DISPLAY_NAME;
        }

        @POST
        public FormValidation doCheckIncludes(
                @AncestorInPath AbstractProject project, @QueryParameter String value, @QueryParameter String basedir)
                throws IOException {
            project.checkPermission(Item.CONFIGURE);
            return ArtifactDeployerSupport.checkIncludes(project, value, basedir);
        }

        @POST
        public FormValidation doCheckExcludes(
                @AncestorInPath AbstractProject project, @QueryParameter String value, @QueryParameter String basedir)
                throws IOException {
            project.checkPermission(Item.CONFIGURE);
            return ArtifactDeployerSupport.checkExcludes(project, value, basedir);
        }

        @POST
        public FormValidation doCheckRemote(@AncestorInPath AbstractProject project, @QueryParameter String value)
                throws IOException {
            if (project != null) {
                project.checkPermission(Item.CONFIGURE);
            }
            return ArtifactDeployerSupport.checkRemote(value);
        }
    }
}
