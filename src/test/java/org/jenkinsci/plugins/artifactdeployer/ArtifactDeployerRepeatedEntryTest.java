package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.EnvVars;
import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.EnvironmentContributingAction;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.InvisibleAction;
import hudson.model.Run;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** Entries with the same settings have the same id, so the build has to keep what each of them deployed (#202). */
@WithJenkins
class ArtifactDeployerRepeatedEntryTest {

    @TempDir
    Path base;

    @Test
    void theSameBuildStepTwiceKeepsTheFilesOfBoth(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFile("a.txt"));
        project.getBuildersList().add(buildStep(remote.toString()));
        project.getBuildersList().add(new WriteFile("b.txt"));
        project.getBuildersList().add(buildStep(remote.toString()));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        assertEquals(List.of("a.txt", "b.txt"), listedFiles(build));

        build.delete();

        assertFalse(Files.exists(remote), "both files are deleted, so the remote location is empty");
    }

    @Test
    void theSamePostBuildEntryTwiceKeepsTheFilesOfTheFirst(JenkinsRule j) throws Exception {
        Path remote = base.resolve("deploy");
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFile("a.txt"));
        // The second entry has nothing left to copy, the file is already up to date.
        project.getPublishersList()
                .add(new ArtifactDeployerPublisher(
                        List.of(entry(remote.toString()), entry(remote.toString())), false));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        assertEquals(List.of("a.txt"), listedFiles(build));

        build.delete();

        assertFalse(Files.exists(remote), "the file is deleted, so the remote location is empty");
    }

    @Test
    void theSameBuildStepWithAnotherRemoteLocationCleansUpBoth(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new WriteFile("a/b/file.txt"));
        project.getBuildersList().add(new SetTarget("one"));
        project.getBuildersList().add(buildStep(base + "/${TARGET}"));
        project.getBuildersList().add(new SetTarget("other"));
        project.getBuildersList().add(buildStep(base + "/${TARGET}"));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertTrue(Files.exists(base.resolve("one/a/b/file.txt")), "the first step deployed the file");
        assertTrue(Files.exists(base.resolve("other/a/b/file.txt")), "the second step deployed the file");

        build.delete();

        assertFalse(Files.exists(base.resolve("one")), "nothing else was in the first remote location");
        assertFalse(Files.exists(base.resolve("other")), "nothing else was in the second remote location");
    }

    private static ArtifactDeployerBuilder buildStep(String remote) {
        return new ArtifactDeployerBuilder("**/*.txt", null, null, remote, false, false, true, false);
    }

    private static ArtifactDeployerEntry entry(String remote) {
        return new ArtifactDeployerEntry("**/*.txt", null, null, remote, false, false, true, false);
    }

    private static List<String> listedFiles(FreeStyleBuild build) {
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
        return new DeployedArtifactsResult(action)
                .getAllArtifacts().stream().map(ArtifactDeployerVO::getFileName).toList();
    }

    private static class WriteFile extends TestBuilder {
        private final String path;

        WriteFile(String path) {
            this.path = path;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws IOException, InterruptedException {
            FilePath file = build.getWorkspace().child(path);
            file.getParent().mkdirs();
            file.write("content", "UTF-8");
            return true;
        }
    }

    private static class SetTarget extends TestBuilder {
        private final String target;

        SetTarget(String target) {
            this.target = target;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
            build.addAction(new Target(target));
            return true;
        }
    }

    private static class Target extends InvisibleAction implements EnvironmentContributingAction {
        private final String target;

        Target(String target) {
            this.target = target;
        }

        @Override
        public void buildEnvironment(Run<?, ?> run, EnvVars env) {
            env.put("TARGET", target);
        }
    }
}
