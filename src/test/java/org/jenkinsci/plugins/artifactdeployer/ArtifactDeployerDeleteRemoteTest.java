package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.util.XStream2;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jenkinsci.plugins.artifactdeployer.service.ArtifactDeployerManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * "Delete remote artifacts when the build is deleted" must remove everything the deployment created, including the
 * folders that were empty in the workspace or that only held excluded files (#169), and nothing that is not its own.
 */
@WithJenkins
class ArtifactDeployerDeleteRemoteTest {

    @TempDir
    Path base;

    @Test
    void deletingTheBuildRemovesEmptyAndExcludedOnlyFolders(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false);
        assertDeployed(remote);

        build.delete();

        assertFalse(Files.exists(remote), "nothing from the deployment should be left after deleting the build");
    }

    @Test
    void deletingTheBuildRemovesEmptyAndExcludedOnlyFoldersWhenDeployedByTheBuildStep(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, true);
        assertDeployed(remote);

        build.delete();

        assertFalse(Files.exists(remote), "nothing from the deployment should be left after deleting the build");
    }

    @Test
    void deletingTheBuildRemovesTheFoldersWhenItWasDeployedFromAnAgent(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false, true);
        assertDeployed(remote);

        build.delete();

        assertFalse(Files.exists(remote), "the folders are removed through the channel of the agent");
    }

    @Test
    void deletingTheBuildKeepsWhatIsNotFromTheDeployment(JenkinsRule j) throws Exception {
        Path remote = base.resolve("shared");
        Files.createDirectories(remote.resolve("other-team"));
        Files.writeString(remote.resolve("other-team/report.txt"), "not ours");
        Files.writeString(remote.resolve("other.txt"), "not ours");
        FreeStyleBuild build = deploy(j, remote, false);
        assertDeployed(remote);

        build.delete();

        assertFalse(Files.exists(remote.resolve("empty")));
        assertFalse(Files.exists(remote.resolve("only-excluded")));
        assertFalse(Files.exists(remote.resolve("keep")));
        assertTrue(Files.isRegularFile(remote.resolve("other.txt")), "a file that was there before must stay");
        assertTrue(
                Files.isRegularFile(remote.resolve("other-team/report.txt")),
                "a folder that was there before must stay");
    }

    @Test
    void deletingTheBuildAfterJenkinsReloadStillRemovesTheFolders(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false);
        String projectName = build.getParent().getFullName();

        j.jenkins.reload();

        FreeStyleProject reloaded = (FreeStyleProject) j.jenkins.getItemByFullName(projectName);
        assertEquals(
                3,
                reloaded.getLastBuild()
                                .getAction(ArtifactDeployerBuildAction.class)
                                .getCreatedDirectories()
                                .values()
                                .iterator()
                                .next()
                                .size()
                        - 1);
        reloaded.getLastBuild().delete();

        assertFalse(Files.exists(remote), "the folders must be known after the build was loaded from disk");
    }

    @Test
    void thePageOfDeployedArtifactsListsOnlyFiles(JenkinsRule j) throws Exception {
        FreeStyleBuild build = deploy(j, base.resolve("deploy"), false);
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);

        assertEquals(1, action.getDeployedArtifactsCount());
        assertEquals(1, new DeployedArtifactsResult(action).getAllArtifacts().size());
    }

    @Test
    void aBuildSavedBeforeFoldersWereRecordedStillDeletesItsFiles(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false);
        build.getAction(ArtifactDeployerBuildAction.class)
                .getCreatedDirectories()
                .clear();

        build.delete();

        assertFalse(Files.exists(remote.resolve("keep/file.txt")), "the files are removed as before");
    }

    @Test
    void theActionOfAnOldBuildHasNoRecordedFolders(JenkinsRule j) {
        String oldXml =
                "<org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerBuildAction><deployedArtifactsInfo/></org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerBuildAction>";

        ArtifactDeployerBuildAction action = (ArtifactDeployerBuildAction) new XStream2().fromXML(oldXml);

        assertTrue(action.getCreatedDirectories().isEmpty());
    }

    @Test
    void deletingTheBuildAfterItsAgentWasRemovedWarnsAboutWhatIsLeft(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false, true);
        j.jenkins.removeNode(build.getBuiltOn());
        assertNull(build.getWorkspace(), "the workspace of a build whose agent was removed is unknown");

        List<String> warnings = deleteAndRecordWarnings(build);

        assertTrue(
                Files.isRegularFile(remote.resolve("keep/file.txt")),
                "nothing is deleted through another node, where the path may mean something else");
        assertEquals(1, warnings.size(), "one warning for the build: " + warnings);
        String warning = warnings.get(0);
        assertTrue(warning.contains(build.getFullDisplayName()), "the warning names the build: " + warning);
        assertTrue(
                warning.contains(remote.resolve("keep/file.txt").toString()),
                "the warning lists the file that was left: " + warning);
        assertTrue(
                warning.contains(remote.resolve("empty").toString()),
                "the warning lists the folder that was left: " + warning);
    }

    @Test
    void theWarningAboutWhatIsLeftListsALimitedNumberOfPaths(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false, true);
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
        Integer entryId = action.getPublisherEntriesToDelete().iterator().next();
        List<ArtifactDeployerVO> files = new ArrayList<ArtifactDeployerVO>();
        for (int i = 0; i < 100; i++) {
            ArtifactDeployerVO file = new ArtifactDeployerVO();
            file.setRemotePath(remote.resolve("many/file-" + i + ".txt").toString());
            files.add(file);
        }
        action.getDeployedArtifactsInfo().put(entryId, files);
        action.getCreatedDirectories().remove(entryId);
        j.jenkins.removeNode(build.getBuiltOn());

        List<String> warnings = deleteAndRecordWarnings(build);

        assertEquals(1, warnings.size(), "one warning for the build: " + warnings);
        String warning = warnings.get(0);
        assertTrue(warning.contains("100 remote path(s) were left"), "the warning counts all paths: " + warning);
        assertTrue(warning.contains(remote.resolve("many/file-0.txt").toString()), warning);
        assertFalse(warning.contains(remote.resolve("many/file-99.txt").toString()), warning);
        assertTrue(warning.contains("... and 80 more"), "the warning says how many are not listed: " + warning);
    }

    @Test
    void deletingTheBuildAfterItsAgentWasRemovedWarnsNothingWhenNoRemotePathWasRecorded(JenkinsRule j)
            throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false, true);
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
        Integer entryId = action.getPublisherEntriesToDelete().iterator().next();
        action.getDeployedArtifactsInfo().put(entryId, new ArrayList<ArtifactDeployerVO>());
        action.getCreatedDirectories().remove(entryId);
        j.jenkins.removeNode(build.getBuiltOn());
        assertNull(build.getWorkspace(), "the workspace of a build whose agent was removed is unknown");

        List<String> warnings = deleteAndRecordWarnings(build);

        assertTrue(warnings.isEmpty(), "nothing was recorded, so nothing is reported as left: " + warnings);
    }

    @Test
    void theWarningAboutWhatIsLeftDoesNotListWhatALaterBuildDeployed(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleBuild build = deploy(j, remote, false, true);
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
        Integer entryId = action.getPublisherEntriesToDelete().iterator().next();
        ArtifactDeployerVO onlyInTheFirst = new ArtifactDeployerVO();
        onlyInTheFirst.setRemotePath(remote.resolve("old.txt").toString());
        action.getDeployedArtifactsInfo().get(entryId).add(onlyInTheFirst);
        // Without this the second build copies nothing, because the files are up to date, and records nothing.
        new FilePath(remote.toFile()).deleteContents();
        j.buildAndAssertSuccess(build.getProject());
        j.jenkins.removeNode(build.getBuiltOn());

        List<String> warnings = deleteAndRecordWarnings(build);

        assertEquals(1, warnings.size(), "one warning for the build: " + warnings);
        String warning = warnings.get(0);
        assertTrue(warning.contains(remote.resolve("old.txt").toString()), warning);
        assertFalse(
                warning.contains(remote.resolve("keep/file.txt").toString()),
                "the later build deployed this file: " + warning);
    }

    /** Deletes the build and returns the warnings logged by the deletion. */
    private static List<String> deleteAndRecordWarnings(FreeStyleBuild build) throws IOException {
        Logger logger = Logger.getLogger(ArtifactDeployerManager.class.getName());
        List<String> warnings = new CopyOnWriteArrayList<String>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(record.getMessage());
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        logger.addHandler(handler);
        try {
            build.delete();
        } finally {
            logger.removeHandler(handler);
        }
        return warnings;
    }

    private static void assertDeployed(Path remote) {
        assertTrue(Files.isRegularFile(remote.resolve("keep/file.txt")), "the file must be deployed");
        assertTrue(Files.isDirectory(remote.resolve("empty")), "the empty folder is created by the deployment");
        assertTrue(
                Files.isDirectory(remote.resolve("only-excluded")),
                "the folder with only excluded files is created too");
    }

    private static FreeStyleBuild deploy(JenkinsRule j, Path remote, boolean asBuildStep) throws Exception {
        return deploy(j, remote, asBuildStep, false);
    }

    private static FreeStyleBuild deploy(JenkinsRule j, Path remote, boolean asBuildStep, boolean onAgent)
            throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        if (onAgent) {
            // A separate JVM, so the copy and the clean up go through real remoting.
            project.setAssignedNode(j.createOnlineSlave());
        }
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("keep/file.txt").write("content", "UTF-8");
                build.getWorkspace().child("empty").mkdirs();
                build.getWorkspace().child("only-excluded/skip.lib").write("content", "UTF-8");
                return true;
            }
        });
        if (asBuildStep) {
            project.getBuildersList()
                    .add(new ArtifactDeployerBuilder(
                            "**/*", null, "**/*.lib", remote.toString(), false, false, true, false));
        } else {
            ArtifactDeployerEntry entry =
                    new ArtifactDeployerEntry("**/*", null, "**/*.lib", remote.toString(), false, false, true, false);
            project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        }
        return j.buildAndAssertSuccess(project);
    }
}
