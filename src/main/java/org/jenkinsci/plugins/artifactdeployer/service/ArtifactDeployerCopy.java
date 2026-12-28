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
package org.jenkinsci.plugins.artifactdeployer.service;

import hudson.FilePath;
import hudson.Util;
import hudson.model.BuildListener;
import hudson.remoting.VirtualChannel;
import java.io.File;
import java.io.IOException;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import jenkins.security.Roles;
import org.apache.tools.ant.types.FileSet;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerVO;
import org.jenkinsci.remoting.RoleChecker;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerCopy implements FilePath.FileCallable<DeploymentResult> {

    private BuildListener listener;

    private String includes;

    private String excludes;

    private boolean flatten;

    private FilePath outputFilePath;

    private int numberOfCurrentDeployedArtifacts;

    public ArtifactDeployerCopy(
            BuildListener listener,
            String includes,
            String excludes,
            boolean flatten,
            FilePath outputFilePath,
            int numberOfCurrentDeployedArtifacts) {
        this.listener = listener;
        this.includes = includes;
        this.excludes = excludes;
        this.flatten = flatten;
        this.outputFilePath = outputFilePath;
        this.numberOfCurrentDeployedArtifacts = numberOfCurrentDeployedArtifacts;
    }

    public DeploymentResult invoke(File localBasedir, VirtualChannel channel) throws IOException, InterruptedException {

        String remote = outputFilePath.getRemote();
        FileSet fileSet = Util.createFileSet(localBasedir, includes, excludes);
        int inputFiles = fileSet.size();

        if (flatten) {
            warnAboutSameTargets(LocalCopy.findSameTargets(fileSet, new File(remote)));
        }

        LocalCopy localCopy = new LocalCopy();
        LocalCopy.Result copied;
        try {
            copied = localCopy.copy(fileSet, flatten, new File(remote));
        } catch (LocalCopy.CopyFailedException failure) {
            // Some files may already be in the remote location, so the build has to know about them.
            throw new DeploymentFailedException(
                    failure.getMessage(), toDeploymentResult(failure.getPartialResult(), remote), failure.getCause());
        }
        List<File> outputFilesList = copied.getFiles();
        int unchangedFiles = copied.getUnchangedFiles().size();
        if (unchangedFiles > 0) {
            listener.getLogger()
                    .println(String.format(
                            "[ArtifactDeployer] - %d file(s) were not copied because they did not change since an earlier deployment to '%s'.",
                            unchangedFiles, outputFilePath));
        }
        if (inputFiles != outputFilesList.size() + unchangedFiles) {
            listener.getLogger()
                    .println(String.format(
                            "[ArtifactDeployer] - All the files have not been deployed. There were %d input files but only %d were copied. Maybe you need to use the 'Delete content of remote directory' feature for deleting the remote directory before deploying.",
                            inputFiles, outputFilesList.size()));
        } else {
            listener.getLogger()
                    .println(String.format(
                            "[ArtifactDeployer] - %d file(s) have been copied from the '%s' to '%s'.",
                            outputFilesList.size(), localBasedir.getPath(), outputFilePath));
        }

        return toDeploymentResult(copied, remote);
    }

    private void warnAboutSameTargets(Map<File, List<String>> sourcesByTarget) {
        for (Map.Entry<File, List<String>> clash : sourcesByTarget.entrySet()) {
            listener.getLogger()
                    .println(String.format(
                            "[ArtifactDeployer] - WARNING: 'Flatten' is enabled and %d files have the same target '%s', so only one of them is kept: %s",
                            clash.getValue().size(), clash.getKey().getPath(), String.join(", ", clash.getValue())));
        }
    }

    private DeploymentResult toDeploymentResult(LocalCopy.Result copied, String remote) {
        List<ArtifactDeployerVO> deployedArtifactsResultList = new LinkedList<ArtifactDeployerVO>();
        for (File remoteFile : copied.getFiles()) {
            deployedArtifactsResultList.add(toRecord(remoteFile, true));
        }
        for (File remoteFile : copied.getUnchangedFiles()) {
            deployedArtifactsResultList.add(toRecord(remoteFile, false));
        }
        // The remote location itself is created by the plugin, so it goes away with the build when nothing else is in
        // it.
        List<String> createdDirectories = new LinkedList<String>();
        createdDirectories.add(new File(remote).getPath());
        for (File directory : copied.getDirectories()) {
            createdDirectories.add(directory.getPath());
        }
        return new DeploymentResult(deployedArtifactsResultList, createdDirectories);
    }

    private ArtifactDeployerVO toRecord(File remoteFile, boolean deployed) {
        ArtifactDeployerVO deploymentResultEntry = new ArtifactDeployerVO();
        deploymentResultEntry.setId(++numberOfCurrentDeployedArtifacts);
        deploymentResultEntry.setDeployed(deployed);
        deploymentResultEntry.setFileName(remoteFile.getName());
        deploymentResultEntry.setRemotePath(remoteFile.getPath());
        return deploymentResultEntry;
    }

    @Override
    public void checkRoles(RoleChecker roleChecker) throws SecurityException {
        roleChecker.check(this, Roles.SLAVE);
    }
}
