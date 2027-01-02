package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** Builds that deploy to the same remote location: deleting one must not delete what a later one deployed (#199). */
@WithJenkins
class ArtifactDeployerSharedRemoteTest {

    @TempDir
    Path base;

    @Test
    void deletingAnOldBuildKeepsTheFilesOfALaterOneWhenDeployedByThePostBuildAction(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFiles());
        project.getPublishersList()
                .add(new ArtifactDeployerPublisher(
                        List.of(new ArtifactDeployerEntry(
                                "**/*.txt", null, null, remote().toString(), false, true, true, false)),
                        false));

        assertOnlyTheFilesOfTheDeletedBuildAreDeleted(j, project);
    }

    @Test
    void deletingAnOldBuildKeepsTheFilesOfALaterOneWhenDeployedByTheBuildStep(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFiles());
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder(
                        "**/*.txt", null, null, remote().toString(), false, true, true, false));

        assertOnlyTheFilesOfTheDeletedBuildAreDeleted(j, project);
    }

    @Test
    void deletingAnOldBuildKeepsTheEmptyFoldersOfALaterOne(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFiles());
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder(
                        "**", null, "**/*.txt", remote().toString(), false, true, true, false));
        FreeStyleBuild first = j.buildAndAssertSuccess(project);
        FreeStyleBuild second = j.buildAndAssertSuccess(project);
        assertTrue(Files.isDirectory(remote().resolve("empty")), "the folder is deployed");

        first.delete();

        assertTrue(Files.isDirectory(remote().resolve("empty")), "the second build deployed this folder too");

        second.delete();

        assertFalse(Files.exists(remote()), "no build is left");
    }

    @Test
    void deletingAnOldBuildKeepsTheFilesThatDidNotChangeSince(JenkinsRule j) throws Exception {
        FreeStyleProject project = projectWithAnUnchangedFile(j, false);
        FreeStyleBuild first = j.buildAndAssertSuccess(project);
        FreeStyleBuild second = j.buildAndAssertSuccess(project);

        first.delete();

        assertTrue(Files.isRegularFile(remote().resolve("lib.txt")), "the second build deployed the same file");
        j.assertLogContains("1 file(s) were not copied because they did not change", second);
        assertEquals(
                1,
                second.getAction(ArtifactDeployerBuildAction.class).getDeployedArtifactsCount(),
                "the file is an artifact of the second build too");

        second.delete();

        assertFalse(Files.exists(remote()), "no build is left");
    }

    @Test
    void deletingALaterBuildKeepsTheFilesItDidNotCopy(JenkinsRule j) throws Exception {
        FreeStyleProject project = projectWithAnUnchangedFile(j, false);
        FreeStyleBuild first = j.buildAndAssertSuccess(project);
        FreeStyleBuild second = j.buildAndAssertSuccess(project);

        second.delete();

        assertTrue(Files.isRegularFile(remote().resolve("lib.txt")), "the first build copied this file");

        first.delete();

        assertFalse(Files.exists(remote()), "no build is left");
    }

    @Test
    void unchangedFilesAreNotAnEmptyDeployment(JenkinsRule j) throws Exception {
        FreeStyleProject project = projectWithAnUnchangedFile(j, true);
        j.buildAndAssertSuccess(project);

        j.buildAndAssertSuccess(project);
    }

    @Test
    void aNewerFileOfSomethingElseIsNotRecorded(JenkinsRule j) throws Exception {
        FreeStyleProject project = projectWithAnUnchangedFile(j, false);
        Files.createDirectories(remote());
        Files.writeString(remote().resolve("lib.txt"), "library");

        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        assertEquals(0, build.getAction(ArtifactDeployerBuildAction.class).getDeployedArtifactsCount());
        build.delete();
        assertTrue(Files.isRegularFile(remote().resolve("lib.txt")), "the build did not deploy this file");
    }

    @Test
    void deletingABuildKeepsTheFilesOfAnEntryThatKeepsThem(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFiles());
        project.getPublishersList()
                .add(new ArtifactDeployerPublisher(List.of(entry("**/*.txt", true), entry("app.txt", false)), false));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        build.delete();

        assertTrue(Files.isRegularFile(remote().resolve("app.txt")), "the second entry keeps its files");
        assertFalse(Files.exists(remote().resolve("sub")), "only the first entry deployed this folder");
    }

    @Test
    void deletingABuildKeepsTheFilesOfAPostBuildActionThatKeepsThem(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFiles());
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder(
                        "**/*.txt", null, null, remote().toString(), false, false, true, false));
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry("app.txt", false)), false));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        build.delete();

        assertTrue(Files.isRegularFile(remote().resolve("app.txt")), "the post-build action keeps its files");
        assertFalse(Files.exists(remote().resolve("sub")), "only the build step deployed this folder");
    }

    @Test
    void deletingABuildDeletesTheFilesThatAllEntriesDelete(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFiles());
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder(
                        "**/*.txt", null, null, remote().toString(), false, false, true, false));
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry("app.txt", true)), false));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        build.delete();

        assertFalse(Files.exists(remote()), "no entry keeps its files");
    }

    private ArtifactDeployerEntry entry(String includes, boolean deleteRemoteArtifacts) {
        return new ArtifactDeployerEntry(
                includes, null, null, remote().toString(), false, false, deleteRemoteArtifacts, false);
    }

    private FreeStyleProject projectWithAnUnchangedFile(JenkinsRule j, boolean failNoFilesDeploy) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteUnchangedFile());
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder("**/*.txt", null, null, remote().toString(), false, false, true, failNoFilesDeploy));
        return project;
    }

    private void assertOnlyTheFilesOfTheDeletedBuildAreDeleted(JenkinsRule j, FreeStyleProject project)
            throws Exception {
        FreeStyleBuild first = j.buildAndAssertSuccess(project);
        FreeStyleBuild second = j.buildAndAssertSuccess(project);
        FreeStyleBuild third = j.buildAndAssertSuccess(project);
        assertEquals("build 3", Files.readString(remote().resolve("app.txt")));

        first.delete();

        assertTrue(Files.isRegularFile(remote().resolve("app.txt")), "the third build deployed this file last");
        assertTrue(Files.isRegularFile(remote().resolve("sub/app-3.txt")), "only the third build deployed this file");

        third.delete();

        assertFalse(Files.exists(remote().resolve("app.txt")), "no later build deployed this file");
        assertFalse(Files.exists(remote().resolve("sub/app-3.txt")), "no later build deployed this file");

        second.delete();

        assertFalse(Files.exists(remote()), "no build is left");
    }

    private Path remote() {
        return base.resolve("latest");
    }

    /** Writes the same file in each build, with the same modification time, like an incremental build does. */
    private static class WriteUnchangedFile extends TestBuilder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws IOException, InterruptedException {
            FilePath file = build.getWorkspace().child("lib.txt");
            file.write("library", "UTF-8");
            file.touch(1_700_000_000_000L);
            return true;
        }
    }

    /** Writes a file that all builds deploy to the same path, one that only this build has, and an empty folder. */
    private static class WriteFiles extends TestBuilder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws IOException, InterruptedException {
            FilePath workspace = build.getWorkspace();
            workspace.deleteContents();
            workspace.child("empty").mkdirs();
            workspace.child("app.txt").write("build " + build.getNumber(), "UTF-8");
            workspace.child("sub").mkdirs();
            workspace.child("sub/app-" + build.getNumber() + ".txt").write("content", "UTF-8");
            return true;
        }
    }
}
