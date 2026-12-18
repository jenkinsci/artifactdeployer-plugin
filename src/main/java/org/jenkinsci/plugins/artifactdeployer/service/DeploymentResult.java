package org.jenkinsci.plugins.artifactdeployer.service;

import java.io.Serializable;
import java.util.List;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerVO;

/**
 * What one deployment put in the remote location. The directories are kept apart from the files because the files
 * are what the build page lists and offers for download, while the directories are only needed to clean up.
 */
public class DeploymentResult implements Serializable {

    private final List<ArtifactDeployerVO> files;

    private final List<String> directories;

    public DeploymentResult(List<ArtifactDeployerVO> files, List<String> directories) {
        this.files = files;
        this.directories = directories;
    }

    public List<ArtifactDeployerVO> getFiles() {
        return files;
    }

    public List<String> getDirectories() {
        return directories;
    }
}
