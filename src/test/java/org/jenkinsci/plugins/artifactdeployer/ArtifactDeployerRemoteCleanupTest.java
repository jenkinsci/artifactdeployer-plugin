package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The post-build action and the build step delete the remote files in the same way: the empty folders above a deleted
 * file are removed, but never the ones above the remote location of the deployment (#194).
 */
@WithJenkins
class ArtifactDeployerRemoteCleanupTest {

    @TempDir
    Path base;

    @Test
    void thePostBuildActionKeepsTheFoldersAboveTheRemoteLocation(JenkinsRule j) throws Exception {
        Path outer = base.resolve("outer");
        FreeStyleBuild build = deploy(j, outer.resolve("deploy"), false);
        assertTrue(Files.exists(outer.resolve("deploy/a/b/c/file.txt")), "the file was deployed");

        build.delete();

        assertFalse(Files.exists(outer.resolve("deploy")), "the remote location is removed, it is empty");
        assertTrue(Files.isDirectory(outer), "the folder above the remote location is not ours");
    }

    @Test
    void theBuildStepKeepsTheFoldersAboveTheRemoteLocation(JenkinsRule j) throws Exception {
        Path outer = base.resolve("outer");
        FreeStyleBuild build = deploy(j, outer.resolve("deploy"), true);
        assertTrue(Files.exists(outer.resolve("deploy/a/b/c/file.txt")), "the file was deployed");

        build.delete();

        assertFalse(Files.exists(outer.resolve("deploy")), "the remote location is removed, it is empty");
        assertTrue(Files.isDirectory(outer), "the folder above the remote location is not ours");
    }

    @Test
    void theBuildStepRemovesNestedEmptyFolders(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, true);

        build.delete();

        assertFalse(Files.exists(remote.resolve("a")), "a, b and c were only there for the deployed file");
    }

    @Test
    void theFoldersCreatedForTheFilesAreRemovedWhenOnlyFilesAreSelected(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("a/b/c/file.txt").write("content", "UTF-8");
                return true;
            }
        });
        // Only files match, so a, b and c are created by the copy for the file, not as folders of the selection.
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*.txt", null, null, remote.toString(), false, false, true, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertTrue(Files.exists(remote.resolve("a/b/c/file.txt")), "the file was deployed");

        build.delete();

        assertFalse(Files.exists(remote.resolve("a")), "a, b and c were only there for the deployed file");
    }

    @Test
    void bothRemoveOnlyTheImmediateFolderWhenTheBuildDidNotRecordTheFolders(JenkinsRule j) throws Exception {
        for (boolean asBuildStep : new boolean[] {false, true}) {
            Path remote = base.resolve(asBuildStep ? "step" : "post");
            FreeStyleBuild build = deploy(j, remote, asBuildStep);
            // What a build saved before the folders were recorded looks like.
            ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
            Field directories = ArtifactDeployerBuildAction.class.getDeclaredField("createdDirectories");
            directories.setAccessible(true);
            directories.set(action, null);

            build.delete();

            assertFalse(Files.exists(remote.resolve("a/b/c")), "the folder of the file is empty");
            assertTrue(Files.isDirectory(remote.resolve("a/b")), "the remote location is unknown, so go no further");
        }
    }

    private static FreeStyleBuild deploy(JenkinsRule j, Path remote, boolean asBuildStep) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("a/b/c/file.txt").write("content", "UTF-8");
                return true;
            }
        });
        if (asBuildStep) {
            project.getBuildersList()
                    .add(new ArtifactDeployerBuilder("**/*", null, null, remote.toString(), false, false, true, false));
        } else {
            ArtifactDeployerEntry entry =
                    new ArtifactDeployerEntry("**/*", null, null, remote.toString(), false, false, true, false);
            project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        }
        return j.buildAndAssertSuccess(project);
    }
}
