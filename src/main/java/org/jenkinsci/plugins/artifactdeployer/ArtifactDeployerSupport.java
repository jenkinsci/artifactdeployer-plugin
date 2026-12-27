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

import hudson.FilePath;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.BuildListener;
import hudson.util.FormValidation;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.jenkinsci.plugins.artifactdeployer.service.ArtifactDeployerCopy;
import org.jenkinsci.plugins.artifactdeployer.service.ArtifactDeployerManager;
import org.jenkinsci.plugins.artifactdeployer.service.DeploymentFailedException;
import org.jenkinsci.plugins.artifactdeployer.service.DeploymentResult;

/** Deployment and form validation shared by the build step and the post-build action. */
final class ArtifactDeployerSupport {

    private ArtifactDeployerSupport() {}

    /** Deploys one entry, records what was copied and returns the number of deployed files. */
    static int deploy(
            AbstractBuild<?, ?> build,
            BuildListener listener,
            FilePath workspace,
            ArtifactDeployerEntry entry,
            int numberOfDeployedArtifacts,
            Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts,
            Map<Integer, List<String>> createdDirectories)
            throws IOException, InterruptedException {

        final String includes = build.getEnvironment(listener).expand(entry.getIncludes());
        final String excludes = build.getEnvironment(listener).expand(entry.getExcludes());
        final String basedir = build.getEnvironment(listener).expand(entry.getBasedir());
        final ArtifactDeployerManager deployerManager = new ArtifactDeployerManager();
        final String outputPath = deployerManager.validatedRemote(
                build.getEnvironment(listener).expand(entry.getRemote()), entry.isDeleteRemote());

        // Before cleaning up: a deployment that cannot succeed must leave the earlier one in place.
        FilePath basedirFilePath = deployerManager.getBasedirFilePath(workspace, basedir);
        if (entry.isDeleteRemote()
                && entry.isFailNoFilesDeploy()
                && !deployerManager.hasFilesToDeploy(basedirFilePath, includes, excludes)) {
            throw noFilesException(includes, excludes, basedirFilePath.getRemote(), outputPath);
        }

        // Creating the remote directory
        final FilePath outputFilePath = new FilePath(workspace.getChannel(), outputPath);
        try {
            outputFilePath.mkdirs();
        } catch (IOException ioe) {
            throw new ArtifactDeployerException(String.format("Can't create the directory '%s'", outputPath), ioe);
        }

        // Deleting files to remote directory if necessary
        if (entry.isDeleteRemote()) {
            try {
                deployerManager.cleanUp(outputFilePath);
            } catch (IOException ioe) {
                throw new ArtifactDeployerException(String.format("Can't delete contents of '%s'", outputPath), ioe);
            }
        }

        // Copying files to remote directory
        ArtifactDeployerCopy deployerCopy = new ArtifactDeployerCopy(
                listener, includes, excludes, entry.isFlatten(), outputFilePath, numberOfDeployedArtifacts);
        DeploymentResult deployment;
        try {
            deployment = basedirFilePath.act(deployerCopy);
        } catch (DeploymentFailedException failure) {
            // Some files may already be in the remote location: keep them, to delete them with the build.
            record(entry, failure.getPartialResult(), deployedArtifacts, createdDirectories);
            throw failure;
        }
        record(entry, deployment, deployedArtifacts, createdDirectories);

        List<ArtifactDeployerVO> results = deployment.getFiles();
        if (isFailNoFilesDeploy(results, entry)) {
            throw noFilesException(includes, excludes, basedirFilePath.getRemote(), outputPath);
        }
        return results.size();
    }

    private static void record(
            ArtifactDeployerEntry entry,
            DeploymentResult result,
            Map<Integer, List<ArtifactDeployerVO>> deployedArtifacts,
            Map<Integer, List<String>> createdDirectories) {
        ArtifactDeployerBuildAction.append(deployedArtifacts, entry.getUniqueId(), result.getFiles());
        ArtifactDeployerBuildAction.append(createdDirectories, entry.getUniqueId(), result.getDirectories());
    }

    private static ArtifactDeployerException noFilesException(
            String includes, String excludes, String basedir, String outputPath) {
        return new ArtifactDeployerException("Can't find any artifacts to deploy with the following configuration :"
                + printConfiguration(includes, excludes, basedir, outputPath));
    }

    static boolean isFailNoFilesDeploy(List<ArtifactDeployerVO> results, ArtifactDeployerEntry entry) {
        return ((results == null || results.isEmpty()) && entry.isFailNoFilesDeploy());
    }

    static String printConfiguration(String includes, String excludes, String basedir, String outputPath) {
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

    static FormValidation checkIncludes(AbstractProject<?, ?> project, String value, String basedir)
            throws IOException {
        FilePath workspace = project.getSomeWorkspace();
        if (workspace != null && basedir != null && !basedir.trim().isEmpty()) {
            workspace = workspace.child(basedir);
        }

        return FilePath.validateFileMask(workspace, value);
    }

    static FormValidation checkExcludes(AbstractProject<?, ?> project, String value, String basedir)
            throws IOException {
        if (value == null || value.trim().isEmpty()) {
            return FormValidation.ok();
        }
        return checkIncludes(project, value, basedir);
    }

    static FormValidation checkRemote(String value) {
        if (value == null || value.trim().length() == 0) {
            return FormValidation.error("Remote directory is mandatory.");
        }
        return FormValidation.ok();
    }
}
