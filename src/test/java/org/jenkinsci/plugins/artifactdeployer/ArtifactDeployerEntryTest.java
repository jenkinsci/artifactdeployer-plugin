package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.util.XStream2;
import org.junit.jupiter.api.Test;

class ArtifactDeployerEntryTest {

    @Test
    void constructorAndGetters_shouldReturnConfiguredValues() {
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*.jar", "target", "**/*.tmp", "/remote", true, true, true, true);

        assertEquals("**/*.jar", entry.getIncludes());
        assertEquals("target", entry.getBasedir());
        assertEquals("**/*.tmp", entry.getExcludes());
        assertEquals("/remote", entry.getRemote());
        assertTrue(entry.isFlatten());
        assertTrue(entry.isDeleteRemote());
        assertTrue(entry.isDeleteRemoteArtifacts());
        assertTrue(entry.isFailNoFilesDeploy());
    }

    @Test
    void setters_shouldUpdateAllFields() {
        ArtifactDeployerEntry entry = new ArtifactDeployerEntry();

        entry.setIncludes("a");
        entry.setBasedir("b");
        entry.setExcludes("c");
        entry.setRemote("d");
        entry.setFlatten(true);
        entry.setDeleteRemote(true);
        entry.setDeleteRemoteArtifacts(true);
        entry.setFailNoFilesDeploy(true);

        assertEquals("a", entry.getIncludes());
        assertEquals("b", entry.getBasedir());
        assertEquals("c", entry.getExcludes());
        assertEquals("d", entry.getRemote());
        assertTrue(entry.isFlatten());
        assertTrue(entry.isDeleteRemote());
        assertTrue(entry.isDeleteRemoteArtifacts());
        assertTrue(entry.isFailNoFilesDeploy());
    }

    @Test
    void getUniqueId_shouldChangeWhenRelevantFieldChanges() {
        ArtifactDeployerEntry entry1 = new ArtifactDeployerEntry("i", "b", "e", "r", true, false, false, false);
        ArtifactDeployerEntry entry2 = new ArtifactDeployerEntry("i", "b", "e", "r", true, false, false, false);

        assertEquals(entry1.getUniqueId(), entry2.getUniqueId());

        entry2.setFailNoFilesDeploy(true);
        assertNotEquals(entry1.getUniqueId(), entry2.getUniqueId());
    }

    @Test
    void getUniqueId_shouldStayTheSameAsInEarlierReleases() {
        ArtifactDeployerEntry entry = new ArtifactDeployerEntry("i", "b", "e", "r", true, true, true, true);

        assertEquals(1919440214, entry.getUniqueId());
    }
    
    @Test
    void getUniqueId_shouldKeepIdOfOldConfiguration() {
        String xml = "<org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerEntry>"
                + "<includes>i</includes><basedir>b</basedir><excludes>e</excludes><remote>r</remote>"
                + "<flatten>true</flatten><deletingRemote>true</deletingRemote><deleteRemote>true</deleteRemote>"
                + "<deleteRemoteArtifacts>true</deleteRemoteArtifacts>"
                + "<deleteRemoteArtifactsByScript>true</deleteRemoteArtifactsByScript>"
                + "<failNoFilesDeploy>true</failNoFilesDeploy>"
                + "</org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerEntry>";

        ArtifactDeployerEntry entry = (ArtifactDeployerEntry) new XStream2().fromXML(xml);

        assertEquals(1948070326, entry.getUniqueId());
    }
}
