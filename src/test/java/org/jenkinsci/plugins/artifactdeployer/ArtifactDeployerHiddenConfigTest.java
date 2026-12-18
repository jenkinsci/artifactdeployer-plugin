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
import org.jenkins_ci.plugins.flexible_publish.ConditionalPublisher;
import org.jenkins_ci.plugins.flexible_publish.FlexiblePublisher;
import org.jenkins_ci.plugins.run_condition.BuildStepRunner;
import org.jenkins_ci.plugins.run_condition.core.AlwaysRun;
import org.jenkinsci.plugins.conditionalbuildstep.singlestep.SingleConditionalBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The delete listeners look for the plugin in the top-level publishers of the job. When the plugin is wrapped by
 * another one (Flexible Publish, Conditional BuildStep), it is not there, and the deployed files stay (#157).
 * Removing the publisher from the job after the build gives the same situation without the other plugins.
 */
@WithJenkins
class ArtifactDeployerHiddenConfigTest {

    @TempDir
    Path base;

    @Test
    void deletingTheBuildRemovesTheFilesWhenTheJobDoesNotListThePublisherAnymore(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("test.txt").write("content", "UTF-8");
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*", null, null, remote.toString(), false, false, true, false);
        ArtifactDeployerPublisher publisher = new ArtifactDeployerPublisher(List.of(entry), false);
        project.getPublishersList().add(publisher);
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertTrue(Files.exists(remote.resolve("test.txt")), "the file was deployed");

        project.getPublishersList().remove(publisher);
        build.delete();

        assertFalse(Files.exists(remote.resolve("test.txt")), "the file of the deleted build must be removed");
    }

    @Test
    void deletingTheBuildRemovesTheFilesWhenDeployedThroughFlexiblePublish(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("test.txt").write("content", "UTF-8");
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*", null, null, remote.toString(), false, false, true, false);
        ConditionalPublisher conditional = new ConditionalPublisher(
                new AlwaysRun(), new ArtifactDeployerPublisher(List.of(entry), false), new BuildStepRunner.Fail());
        project.getPublishersList().add(new FlexiblePublisher(List.of(conditional)));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertTrue(Files.exists(remote.resolve("test.txt")), "the file was deployed");

        build.delete();

        assertFalse(Files.exists(remote.resolve("test.txt")), "the file of the deleted build must be removed");
    }

    @Test
    void deletingTheBuildRemovesTheFilesWhenDeployedThroughConditionalBuildStep(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("test.txt").write("content", "UTF-8");
                return true;
            }
        });
        project.getBuildersList()
                .add(new SingleConditionalBuilder(
                        new ArtifactDeployerBuilder("**/*", null, null, remote.toString(), false, false, true, false),
                        new AlwaysRun(),
                        new BuildStepRunner.Fail()));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertTrue(Files.exists(remote.resolve("test.txt")), "the file was deployed");

        build.delete();

        assertFalse(Files.exists(remote.resolve("test.txt")), "the file of the deleted build must be removed");
    }

    @Test
    void deletingTheBuildStillUsesTheJobWhenTheBuildDidNotRecordTheEntries(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("test.txt").write("content", "UTF-8");
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*", null, null, remote.toString(), false, false, true, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertTrue(Files.exists(remote.resolve("test.txt")), "the file was deployed");

        // What a build saved by an older version looks like: nothing recorded about the entries.
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
        Field recorded = ArtifactDeployerBuildAction.class.getDeclaredField("publisherEntriesToDelete");
        recorded.setAccessible(true);
        recorded.set(action, null);

        build.delete();

        assertFalse(Files.exists(remote.resolve("test.txt")), "an older build is cleaned up from the job");
    }

    @Test
    void deletingTheBuildKeepsTheFilesWhenTheEntryDidNotAskForIt(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("test.txt").write("content", "UTF-8");
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*", null, null, remote.toString(), false, false, false, false);
        ConditionalPublisher conditional = new ConditionalPublisher(
                new AlwaysRun(), new ArtifactDeployerPublisher(List.of(entry), false), new BuildStepRunner.Fail());
        project.getPublishersList().add(new FlexiblePublisher(List.of(conditional)));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        build.delete();

        assertTrue(Files.exists(remote.resolve("test.txt")), "the option is off, so the file stays");
    }
}
