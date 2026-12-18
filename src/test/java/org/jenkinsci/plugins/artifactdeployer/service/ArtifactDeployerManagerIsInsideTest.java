package org.jenkinsci.plugins.artifactdeployer.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ArtifactDeployerManagerIsInsideTest {

    @Test
    void aFolderBelowTheRootIsInside() {
        assertTrue(ArtifactDeployerManager.isInside("/srv/deploy", "/srv/deploy/a"));
        assertTrue(ArtifactDeployerManager.isInside("/srv/deploy", "/srv/deploy/a/b"));
        assertTrue(ArtifactDeployerManager.isInside("C:\\deploy", "C:\\deploy\\a"));
    }

    @Test
    void theRootItselfAndWhatIsAboveItAreNotInside() {
        assertFalse(ArtifactDeployerManager.isInside("/srv/deploy", "/srv/deploy"));
        assertFalse(ArtifactDeployerManager.isInside("/srv/deploy", "/srv"));
        assertFalse(ArtifactDeployerManager.isInside("C:\\deploy", "C:\\"));
    }

    @Test
    void aSiblingWithTheSamePrefixIsNotInside() {
        assertFalse(ArtifactDeployerManager.isInside("/srv/deploy", "/srv/deploy-old/a"));
    }

    @Test
    void theRootOfTheFileSystemContainsWhatIsBelowIt() {
        assertTrue(ArtifactDeployerManager.isInside("/", "/x"));
        assertTrue(ArtifactDeployerManager.isInside("C:\\", "C:\\x"));
        assertFalse(ArtifactDeployerManager.isInside("/", "/"));
    }

    @Test
    void aTrailingSeparatorOnTheRootIsIgnored() {
        assertTrue(ArtifactDeployerManager.isInside("/srv/deploy/", "/srv/deploy/a"));
        assertFalse(ArtifactDeployerManager.isInside("/srv/deploy/", "/srv/deploy"));
    }
}
