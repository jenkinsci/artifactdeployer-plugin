package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** A deployment that cannot succeed must not clean up what an earlier one left in the remote directory. */
@WithJenkins
class ArtifactDeployerCleanUpSafetyTest {

    @TempDir
    Path remote;

    @ParameterizedTest(name = "build step: {0}, basedir: {1}, on an agent: {2}")
    @CsvSource(
            nullValues = "none",
            value = {
                "false, none, false",
                "true, none, false",
                "false, missing, false",
                "true, missing, false",
                "false, none, true"
            })
    void theEarlierDeploymentStays(boolean asBuildStep, String basedir, boolean onAgent, JenkinsRule j)
            throws Exception {
        Path earlier = Files.writeString(remote.resolve("earlier.txt"), "earlier build");

        deploy(j, "nothing/**", basedir, asBuildStep, onAgent, Result.FAILURE);

        assertTrue(Files.exists(earlier), "the earlier deployment was cleaned up");
    }

    @Test
    void theRemoteDirectoryIsStillCleanedUpWhenFilesMatch(JenkinsRule j) throws Exception {
        Path earlier = Files.writeString(remote.resolve("earlier.txt"), "earlier build");

        deploy(j, "*.txt", null, false, false, Result.SUCCESS);

        assertFalse(Files.exists(earlier), "the remote directory was not cleaned up");
        assertTrue(Files.exists(remote.resolve("new.txt")), "the new file was not deployed");
    }

    private void deploy(
            JenkinsRule j, String includes, String basedir, boolean asBuildStep, boolean onAgent, Result expected)
            throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        if (onAgent) {
            project.setAssignedNode(j.createOnlineSlave());
        }
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("new.txt").write("this build", "UTF-8");
                return true;
            }
        });
        // Clean up the remote directory before deploying, and fail when there is nothing to deploy.
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry(includes, basedir, null, remote.toString(), false, true, false, true);
        if (asBuildStep) {
            project.getBuildersList()
                    .add(new ArtifactDeployerBuilder(
                            includes, basedir, null, remote.toString(), false, true, false, true));
        } else {
            project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        }
        j.buildAndAssertStatus(expected, project);
    }
}
