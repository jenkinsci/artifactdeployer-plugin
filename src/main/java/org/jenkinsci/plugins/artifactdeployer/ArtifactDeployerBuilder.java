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
import hudson.RelativePath;
import hudson.model.*;
import hudson.model.listeners.RunListener;
import hudson.tasks.BuildStepDescriptor;
import hudson.tasks.Builder;
import hudson.util.DescribableList;
import hudson.util.FormValidation;
import java.io.IOException;
import java.io.Serializable;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jenkinsci.plugins.artifactdeployer.service.ArtifactDeployerCopy;
import org.jenkinsci.plugins.artifactdeployer.service.ArtifactDeployerManager;
import org.jenkinsci.plugins.artifactdeployer.service.DeployedArtifactsActionManager;
import org.jenkinsci.plugins.artifactdeployer.service.DeploymentResult;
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

        listener.getLogger().println("[ArtifactDeployer] - Starting deployment from the build step ...");
        DeployedArtifactsActionManager deployedArtifactsService = DeployedArtifactsActionManager.getInstance();
        ArtifactDeployerBuildAction artifactDeployerBuildActionAction =
                deployedArtifactsService.getOrCreateAction(build);
        final FilePath workspace = build.getWorkspace();
        Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts;
        Map<Integer, List<String>> createdDirectories = new HashMap<Integer, List<String>>();
        try {
            deployedArtifacts = processDeployment(build, listener, workspace, createdDirectories);
        } catch (ArtifactDeployerException ae) {
            listener.getLogger().println("[ArtifactDeployer] - [ERROR] -  Failed to deploy. " + ae.getMessage());
            if (ae.getCause() != null) {
                listener.getLogger()
                        .println("[ArtifactDeployer] - [ERROR] - "
                                + ae.getCause().getMessage());
            }
            build.setResult(Result.FAILURE);
            return false;
        }

        artifactDeployerBuildActionAction.setArtifactsInfo(build, deployedArtifacts);
        artifactDeployerBuildActionAction.setCreatedDirectories(createdDirectories);
        listener.getLogger().println("[ArtifactDeployer] - Stopping deployment from the build step ...");

        return true;
    }

    private Map<Integer, List<ArtifactDeployerVO>> processDeployment(
            final AbstractBuild<?, ?> build,
            final BuildListener listener,
            FilePath workspace,
            Map<Integer, List<String>> createdDirectories)
            throws IOException, InterruptedException {

        Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts = new HashMap<Integer, List<ArtifactDeployerVO>>();
        final String includes = build.getEnvironment(listener).expand(entry.getIncludes());
        final String excludes = build.getEnvironment(listener).expand(entry.getExcludes());
        final String basedir = build.getEnvironment(listener).expand(entry.getBasedir());
        final String outputPath = build.getEnvironment(listener).expand(entry.getRemote());
        final boolean flatten = entry.isFlatten();
        new ArtifactDeployerManager().validateRemote(outputPath, entry.isDeleteRemote());

        // Creating the remote directory
        final FilePath outputFilePath = new FilePath(workspace.getChannel(), outputPath);
        try {
            outputFilePath.mkdirs();
        } catch (IOException ioe) {
            throw new ArtifactDeployerException(String.format("Can't create the directory '%s'", outputPath), ioe);
        }

        // Deleting files to remote directory if necessary
        boolean deletedPreviously = entry.isDeleteRemote();
        if (deletedPreviously) {
            try {
                outputFilePath.deleteContents();
            } catch (IOException ioe) {
                throw new ArtifactDeployerException(String.format("Can't delete contents of '%s'", outputPath), ioe);
            }
        }

        // Copying files to remote directory
        DeployedArtifactsActionManager deployedArtifactsService = DeployedArtifactsActionManager.getInstance();
        ArtifactDeployerBuildAction artifactDeployerBuildActionAction =
                deployedArtifactsService.getOrCreateAction(build);
        int numberOfCurrentDeployedArtifacts = artifactDeployerBuildActionAction.getDeployedArtifactsCount();
        ArtifactDeployerCopy deployerCopy = new ArtifactDeployerCopy(
                listener, includes, excludes, flatten, outputFilePath, numberOfCurrentDeployedArtifacts);
        ArtifactDeployerManager deployerManager = new ArtifactDeployerManager();
        FilePath basedirFilePath = deployerManager.getBasedirFilePath(workspace, basedir);
        DeploymentResult deployment = basedirFilePath.act(deployerCopy);
        List<ArtifactDeployerVO> results = deployment.getFiles();

        if (isFailNoFilesDeploy(results, entry)) {
            throw new ArtifactDeployerException("Can't find any artifacts to deploy with the following configuration :"
                    + printConfiguration(includes, excludes, basedirFilePath.getRemote(), outputPath));
        }

        deployedArtifacts.put(entry.getUniqueId(), results);
        createdDirectories.put(entry.getUniqueId(), deployment.getDirectories());
        return deployedArtifacts;
    }

    boolean isFailNoFilesDeploy(List<ArtifactDeployerVO> results, ArtifactDeployerEntry entry) {
        return ((results == null || results.isEmpty()) && entry.isFailNoFilesDeploy());
    }

    String printConfiguration(String includes, String excludes, String basedir, String outputPath) {
        StringBuffer sb = new StringBuffer();

        if (includes != null) {
            sb.append(",includes:").append(includes);
        }
        if (excludes != null) {
            sb.append(",excludes:").append(excludes);
        }

        sb.append(",basedir:").append(basedir);
        sb.append(",outPath:").append(outputPath);
        sb.append("]");

        sb = sb.replace(0, 1, "[");

        return sb.toString();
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

        private final Logger logger = Logger.getLogger(DeleteRemoteArtifactFromBuilder.class.getName());

        @Override
        public void onDeleted(AbstractBuild build) {

            FreeStyleProject freeStyleProject;
            if (!(build.getProject() instanceof FreeStyleProject)) {
                return;
            }
            freeStyleProject = (FreeStyleProject) build.getProject();
            DescribableList<Builder, Descriptor<Builder>> projectBuilders = freeStyleProject.getBuildersList();
            Iterator<Builder> it = projectBuilders.iterator();

            // Compute ArtifactDeployerBuilder elements
            List<ArtifactDeployerBuilder> artifactDeployerBuilders = new ArrayList<ArtifactDeployerBuilder>();
            while (it.hasNext()) {
                Builder builder = it.next();
                if (DescriptorImpl.DISPLAY_NAME.equals(builder.getDescriptor().getDisplayName())) {
                    ArtifactDeployerBuilder instance = (ArtifactDeployerBuilder) builder;
                    artifactDeployerBuilders.add(instance);
                }
            }

            // Process all ArtifactDeployerBuilder instance
            for (ArtifactDeployerBuilder artifactDeployerBuilder : artifactDeployerBuilders) {
                ArtifactDeployerBuildAction artifactDeployerBuildAction =
                        build.getAction(ArtifactDeployerBuildAction.class);
                if (artifactDeployerBuildAction != null) {
                    Map<Integer, List<ArtifactDeployerVO>> info =
                            artifactDeployerBuildAction.getDeployedArtifactsInfo();
                    if (info != null) {
                        ArtifactDeployerEntry entry = artifactDeployerBuilder.getEntry();

                        // Delete output directly
                        if (entry.isDeleteRemoteArtifacts()) {
                            List<ArtifactDeployerVO> listArtifacts = info.get(entry.getUniqueId());
                            if (listArtifacts != null) {
                                FilePath workspace = build.getWorkspace();
                                if (workspace != null) {
                                    for (ArtifactDeployerVO vo : listArtifacts) {
                                        FilePath remoteArtifactPath =
                                                new FilePath(workspace.getChannel(), vo.getRemotePath());
                                        try {
                                            if (remoteArtifactPath.exists()) {
                                                remoteArtifactPath.deleteRecursive();
                                            }

                                            if (remoteArtifactPath.getParent().exists()
                                                    && remoteArtifactPath
                                                                    .getParent()
                                                                    .list()
                                                                    .size()
                                                            == 0) {
                                                remoteArtifactPath.getParent().delete();
                                            }

                                        } catch (IOException ioe) {
                                            logger.log(Level.SEVERE, "Error when deleting artifacts.", ioe);
                                        } catch (InterruptedException ie) {
                                            logger.log(Level.SEVERE, "Error when deleting artifacts.", ie);
                                        }
                                    }
                                }
                            }

                            // Last, because a directory is only deleted when it is empty.
                            List<String> createdDirectories = artifactDeployerBuildAction
                                    .getCreatedDirectories()
                                    .get(entry.getUniqueId());
                            FilePath directoriesWorkspace = build.getWorkspace();
                            if (createdDirectories != null && directoriesWorkspace != null) {
                                new ArtifactDeployerManager()
                                        .deleteEmptyDirectories(directoriesWorkspace.getChannel(), createdDirectories);
                            }
                        }
                    }
                }
            }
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
                @AncestorInPath AbstractProject project,
                @QueryParameter String value,
                @RelativePath("..") @QueryParameter String basedir)
                throws IOException {
            project.checkPermission(Item.CONFIGURE);

            FilePath workspace = project.getSomeWorkspace();
            if (workspace != null && basedir != null && !basedir.trim().isEmpty()) {
                workspace = workspace.child(basedir);
            }

            return FilePath.validateFileMask(workspace, value);
        }

        @POST
        public FormValidation doCheckExcludes(
                @AncestorInPath AbstractProject project,
                @QueryParameter String value,
                @RelativePath("..") @QueryParameter String basedir)
                throws IOException {
            project.checkPermission(Item.CONFIGURE);

            if (value == null || value.trim().isEmpty()) {
                return FormValidation.ok();
            }

            FilePath workspace = project.getSomeWorkspace();
            if (workspace != null && basedir != null && !basedir.trim().isEmpty()) {
                workspace = workspace.child(basedir);
            }

            return FilePath.validateFileMask(workspace, value);
        }

        @POST
        public FormValidation doCheckRemote(@AncestorInPath AbstractProject project, @QueryParameter String value)
                throws IOException {
            if (project != null) {
                project.checkPermission(Item.CONFIGURE);
            }
            if (value == null || value.trim().length() == 0) {
                return FormValidation.error("Remote directory is mandatory.");
            }
            return FormValidation.ok();
        }
    }
}
