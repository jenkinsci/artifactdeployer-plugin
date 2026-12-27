package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.console.LineTransformationOutputStream;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.tasks.BuildWrapper;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SingleFileSCM;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * An old build is deleted while a later one deploys to the same remote location. Jenkins discards the old builds in the
 * background when a build is finished, so the next one may be running already.
 */
@WithJenkins
class ArtifactDeployerDeleteDuringDeploymentTest {

    @TempDir
    Path base;

    @Test
    void theBuildStepKeepsWhatItJustCopied(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder(
                        "**/*.txt", null, null, remote().toString(), false, true, true, false));

        assertTheLaterBuildKeepsItsFile(j, project);
    }

    @Test
    void thePostBuildActionKeepsWhatItJustCopied(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getPublishersList()
                .add(new ArtifactDeployerPublisher(
                        List.of(new ArtifactDeployerEntry(
                                "**/*.txt", null, null, remote().toString(), false, true, true, false)),
                        false));

        assertTheLaterBuildKeepsItsFile(j, project);
    }

    private void assertTheLaterBuildKeepsItsFile(JenkinsRule j, FreeStyleProject project) throws Exception {
        project.setScm(new SingleFileSCM("app.txt", "content"));
        FreeStyleBuild first = j.buildAndAssertSuccess(project);
        PauseAfterCopy pause = new PauseAfterCopy();
        project.getBuildWrappersList().add(pause);
        Future<FreeStyleBuild> second = project.scheduleBuild2(0);
        FutureTask<Void> deletion = new FutureTask<>(() -> {
            first.delete();
            return null;
        });
        try {
            assertTrue(pause.copied.await(1, TimeUnit.MINUTES), "the second build copied its file");

            Thread thread = new Thread(deletion, "delete the first build");
            thread.start();
            // The deletion is over, or it waits for the deployment.
            while (thread.isAlive() && thread.getState() != Thread.State.WAITING) {
                Thread.sleep(10);
            }
        } finally {
            pause.goOn.countDown();
        }

        j.assertBuildStatusSuccess(second);
        deletion.get(1, TimeUnit.MINUTES);
        assertEquals(1, project.getBuilds().size(), "the first build is deleted");
        assertTrue(Files.isRegularFile(remote().resolve("app.txt")), "the second build deployed this file");
    }

    private Path remote() {
        return base.resolve("latest");
    }

    /** Stops the build when the files are copied, before it records them. */
    private static class PauseAfterCopy extends BuildWrapper {

        private final transient CountDownLatch copied = new CountDownLatch(1);

        private final transient CountDownLatch goOn = new CountDownLatch(1);

        @Override
        public Environment setUp(AbstractBuild build, Launcher launcher, BuildListener listener) {
            return new Environment() {};
        }

        @Override
        public OutputStream decorateLogger(AbstractBuild build, OutputStream logger) {
            return new LineTransformationOutputStream.Delegating(logger) {
                @Override
                protected void eol(byte[] line, int length) throws IOException {
                    out.write(line, 0, length);
                    if (new String(line, 0, length, StandardCharsets.UTF_8).contains("have been copied")) {
                        copied.countDown();
                        try {
                            goOn.await();
                        } catch (InterruptedException e) {
                            throw new InterruptedIOException();
                        }
                    }
                }
            };
        }
    }
}
