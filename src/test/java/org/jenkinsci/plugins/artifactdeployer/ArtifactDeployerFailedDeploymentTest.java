package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * A deployment that fails partway must still be cleaned up when its build is deleted: what was already copied is
 * recorded, even though the build failed (#193).
 */
@WithJenkins
class ArtifactDeployerFailedDeploymentTest {

    @TempDir
    Path base;

    @Test
    void theFilesOfAnEntryThatWasCopiedBeforeAnotherOneFailedAreRemoved(JenkinsRule j) throws Exception {
        Path first = base.resolve("first");
        FreeStyleProject project = projectWithFiles(j, 1, false);
        ArtifactDeployerEntry copied =
                new ArtifactDeployerEntry("copy/**", null, null, first.toString(), false, false, true, false);
        // Nothing matches, and it asks to fail in that case.
        ArtifactDeployerEntry failing = new ArtifactDeployerEntry(
                "nothing/**", null, null, base.resolve("second").toString(), false, false, true, true);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(copied, failing), false));
        FreeStyleBuild build = j.buildAndAssertStatus(Result.FAILURE, project);
        assertTrue(Files.exists(first.resolve("copy/f00.txt")), "the first entry was copied");

        build.delete();

        assertFalse(Files.exists(first), "what the first entry copied is removed with the build");
    }

    @Test
    void aFileThatWasThereBeforeTheFailedDeploymentIsNotRemovedWithTheBuild(JenkinsRule j) throws Exception {
        assumeAFileCanBeMadeUnreadable();
        Path remote = base.resolve("deploy");
        // Left by an earlier deployment, older than the file of this build, so the copy would overwrite it.
        Path shared = Files.createDirectories(remote).resolve("z-shared.txt");
        Files.writeString(shared, "earlier build");
        Files.setLastModifiedTime(shared, java.nio.file.attribute.FileTime.fromMillis(1_000_000L));
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("z-shared.txt").write("this build", "UTF-8");
                build.getWorkspace().child("a-unreadable.txt").write("content", "UTF-8");
                new File(build.getWorkspace().child("a-unreadable.txt").getRemote()).setReadable(false, false);
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("*.txt", null, null, remote.toString(), false, false, true, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        FreeStyleBuild build = j.buildAndAssertStatus(Result.FAILURE, project);

        build.delete();

        assertTrue(Files.exists(shared), "the file of an earlier deployment is not ours to delete");
    }

    @Test
    void theFilesCopiedBeforeAFileCouldNotBeReadAreRemovedForThePostBuildAction(JenkinsRule j) throws Exception {
        assertPartialCopyIsRemoved(j, false, false);
    }

    @Test
    void theFilesCopiedBeforeAFileCouldNotBeReadAreRemovedForTheBuildStep(JenkinsRule j) throws Exception {
        assertPartialCopyIsRemoved(j, true, false);
    }

    @Test
    void theFilesCopiedBeforeAFileCouldNotBeReadAreRemovedWhenBuiltOnAnAgent(JenkinsRule j) throws Exception {
        assertPartialCopyIsRemoved(j, false, true);
    }

    private void assertPartialCopyIsRemoved(JenkinsRule j, boolean asBuildStep, boolean onAgent) throws Exception {
        assumeAFileCanBeMadeUnreadable();
        Path remote = base.resolve("deploy");
        FreeStyleProject project = projectWithFiles(j, 20, true);
        if (onAgent) {
            project.setAssignedNode(j.createOnlineSlave());
        }
        if (asBuildStep) {
            project.getBuildersList()
                    .add(new ArtifactDeployerBuilder("**/*", null, null, remote.toString(), false, false, true, false));
        } else {
            ArtifactDeployerEntry entry =
                    new ArtifactDeployerEntry("**/*", null, null, remote.toString(), false, false, true, false);
            project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        }
        FreeStyleBuild build = j.buildAndAssertStatus(Result.FAILURE, project);
        // The order of the copy is not defined: it only proves something when some files made it before the failure.
        assumeTrue(countFiles(remote) > 0, "the unreadable file was the first one to be copied");

        build.delete();

        assertEquals(0, countFiles(remote), "what was copied before the failure is removed with the build");
    }

    private static FreeStyleProject projectWithFiles(JenkinsRule j, int count, boolean oneUnreadable) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                for (int i = 0; i < count; i++) {
                    build.getWorkspace()
                            .child(String.format("copy/f%02d.txt", i))
                            .write("content", "UTF-8");
                }
                if (oneUnreadable) {
                    build.getWorkspace().child("copy/zz-unreadable.txt").write("content", "UTF-8");
                    new File(build.getWorkspace()
                                    .child("copy/zz-unreadable.txt")
                                    .getRemote())
                            .setReadable(false, false);
                }
                return true;
            }
        });
        return project;
    }

    private void assumeAFileCanBeMadeUnreadable() throws IOException {
        File probe = Files.createFile(base.resolve("probe.txt")).toFile();
        probe.setReadable(false, false);
        boolean readable = probe.canRead();
        probe.setReadable(true, false);
        assumeFalse(readable, "this system, or this user, can read any file");
    }

    private static long countFiles(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile).count();
        }
    }
}
