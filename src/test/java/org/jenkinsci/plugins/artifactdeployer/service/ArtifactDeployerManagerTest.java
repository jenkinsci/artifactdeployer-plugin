package org.jenkinsci.plugins.artifactdeployer.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.FilePath;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArtifactDeployerManagerTest {

    @Test
    void missingWorkspaceReportsDeploymentFailure() {
        ArtifactDeployerException error =
                assertThrows(ArtifactDeployerException.class, () -> ArtifactDeployerManager.requireWorkspace(null));
        assertEquals("Cannot deploy artifacts because the build workspace is unavailable.", error.getMessage());
    }

    @TempDir
    Path tempDir;

    @Test
    void getBasedirFilePath_whenBasedirNull_shouldReturnWorkspace() {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();
        FilePath workspace = new FilePath(tempDir.toFile());

        FilePath result = manager.getBasedirFilePath(workspace, null);

        assertSame(workspace, result);
    }

    @Test
    void getBasedirFilePath_whenChildExists_shouldReturnChild() throws Exception {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();
        FilePath workspace = new FilePath(tempDir.toFile());
        Files.createDirectories(tempDir.resolve("dist"));

        FilePath result = manager.getBasedirFilePath(workspace, "dist");

        assertEquals(workspace.child("dist").getRemote(), result.getRemote());
    }

    @Test
    void getBasedirFilePath_whenChildMissing_shouldThrowHelpfulException() {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();
        FilePath workspace = new FilePath(tempDir.toFile());

        ArtifactDeployerException exception =
                assertThrows(ArtifactDeployerException.class, () -> manager.getBasedirFilePath(workspace, "missing"));

        assertEquals("The basedir path 'missing' from the workspace doesn't exist.", exception.getMessage());
    }

    @Test
    void validateRemote_whenBlank_shouldThrow() {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();

        for (String blank : new String[] {null, "", "   "}) {
            ArtifactDeployerException exception =
                    assertThrows(ArtifactDeployerException.class, () -> manager.validateRemote(blank, false));
            assertEquals(
                    "The Remote File Location is empty. Set it to the directory to deploy to.", exception.getMessage());
        }
    }

    @Test
    void validateRemote_whenRelativeWithCleanUp_shouldThrow() {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();

        for (String relative : new String[] {".", "deploy", "../out"}) {
            ArtifactDeployerException exception =
                    assertThrows(ArtifactDeployerException.class, () -> manager.validateRemote(relative, true));
            assertEquals(
                    String.format(
                            "The Remote File Location '%s' is not an absolute path. "
                                    + "Use an absolute path when 'Clean-up remote directory before deployment' is enabled.",
                            relative),
                    exception.getMessage());
        }
    }

    @Test
    void validateRemote_whenRelativeWithoutCleanUp_shouldPass() {
        new ArtifactDeployerManager().validateRemote("deploy", false);
    }

    @Test
    void validateRemote_whenAbsoluteWithCleanUp_shouldPass() {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();

        for (String absolute :
                new String[] {"/nfs/build/deploy/1", "C:\\deploy\\1", "D:/deploy", "\\\\server\\share\\deploy"}) {
            manager.validateRemote(absolute, true);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Unix
                "/",
                "//",
                "/.",
                "/..",
                "/deploy/..",
                "/deploy/../",
                "/deploy/./1/../..",
                "/deploy/../../..",
                // Windows drive
                "C:\\",
                "c:/",
                "C:\\.",
                "C:\\deploy\\..",
                "C:\\deploy/1\\../..",
                "/C:/",
                "C:\\...",
                // UNC share
                "\\\\server",
                "\\\\server\\share",
                "\\\\server\\share\\",
                "\\\\server\\share\\deploy\\..",
                "\\\\server\\share\\..\\..",
                "//server/share"
            })
    void validateRemote_whenRootWithCleanUp_shouldThrow(String root) {
        ArtifactDeployerManager manager = new ArtifactDeployerManager();

        ArtifactDeployerException exception =
                assertThrows(ArtifactDeployerException.class, () -> manager.validateRemote(root, true));

        assertEquals(
                String.format(
                        "The Remote File Location '%s' is the root of a file system. "
                                + "Use a directory below it when 'Clean-up remote directory before deployment' is enabled.",
                        root),
                exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/deploy",
                "/deploy/../other",
                "/../deploy",
                "/.deploy",
                "C:\\deploy",
                "C:\\deploy\\..\\other",
                "\\\\server\\share\\deploy",
                "\\\\server\\share\\..\\deploy"
            })
    void validateRemote_whenBelowRootWithCleanUp_shouldPass(String remote) {
        assertEquals(remote, new ArtifactDeployerManager().validatedRemote(remote, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "C:\\", "\\\\server\\share"})
    void validateRemote_whenRootWithoutCleanUp_shouldPass(String root) {
        assertEquals(root, new ArtifactDeployerManager().validatedRemote(root, false));
    }
}
