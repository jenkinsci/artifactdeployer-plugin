package org.jenkinsci.plugins.artifactdeployer.service;

import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;

/**
 * A deployment that failed after it had started copying. It carries what was already put in the remote location, so
 * the build can still delete it later. It travels from the agent to the controller, hence the serializable result.
 */
public class DeploymentFailedException extends ArtifactDeployerException {

    private static final long serialVersionUID = 1L;

    private final DeploymentResult partialResult;

    public DeploymentFailedException(String message, DeploymentResult partialResult, Throwable cause) {
        super(message, cause);
        this.partialResult = partialResult;
    }

    /** @return the files and folders that may have been put in the remote location before the failure */
    public DeploymentResult getPartialResult() {
        return partialResult;
    }
}
