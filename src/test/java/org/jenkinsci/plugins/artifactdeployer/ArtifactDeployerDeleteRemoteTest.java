package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.util.XStream2;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
