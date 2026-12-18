package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ArtifactDeployerProjectActionTest {

    @Test
    void metadataMethods_shouldReturnExpectedValues() {
        ArtifactDeployerProjectAction action = new ArtifactDeployerProjectAction(null);

        assertEquals("package.gif", action.getIconFileName());
        assertEquals("Last Successful Deployed Artifacts", action.getDisplayName());
        assertEquals("lastSuccessfulBuild//deployedArtifacts", action.getUrlName());
    }
}
