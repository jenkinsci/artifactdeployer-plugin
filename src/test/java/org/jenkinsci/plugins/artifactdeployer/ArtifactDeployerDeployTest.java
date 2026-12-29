package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.FilePath;
import hudson.Functions;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.htmlunit.Page;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Runs a real freestyle build with the ArtifactDeployer post-build action, once on the controller and once on a
 * remote agent (a separate JVM), so the copy code runs with the plugin's own class loader and its bundled libraries.
 */
@WithJenkins
class ArtifactDeployerDeployTest {

    @TempDir
    Path target;

    @Test
    void deploysOnController(JenkinsRule j) throws Exception {
        assertDeployed(j, false);
    }

    @Test
    void deploysOnRemoteAgent(JenkinsRule j) throws Exception {
        assertDeployed(j, true);
    }

    @Test
    void downloadLinkServesTheDeployedFile(JenkinsRule j) throws Exception {
        FreeStyleBuild build = assertDeployed(j, false);

        JenkinsRule.WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(build.getUrl() + "deployedArtifacts/");

        HtmlAnchor download = page.getAnchorByText("hello.sh");
        assertNotNull(download, "Artifact filename should be a download link");

        Page file = download.click();

        assertEquals(200, file.getWebResponse().getStatusCode());
        assertEquals("echo hi", file.getWebResponse().getContentAsString());
    }

    @Test
    void downloadLinksServeTheRightFilesAcrossBuildStepAndPostBuildAction(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        List<String> files = List.of("a1.txt", "a2.txt", "a3.txt", "b1.log", "b2.log");
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                for (String name : files) {
                    build.getWorkspace().child(name).write(name, "UTF-8");
                }
                return true;
            }
        });
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder("*.txt", null, null, target.toString(), false, false, false, false));
        ArtifactDeployerEntry logs =
                new ArtifactDeployerEntry("*.log", null, null, target.toString(), false, false, false, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(logs), false));

        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        HtmlPage page = j.createWebClient().goTo(build.getUrl() + "deployedArtifacts/");
        for (String name : files) {
            HtmlAnchor download = page.getFirstByXPath("//tr[td[contains(., '" + name + "')]]//a");
            assertNotNull(download, name);
            Page file = download.click();
            assertEquals(name, file.getWebResponse().getContentAsString(), name);
        }
    }

    @Test
    void downloadLinkServesTheFileDeployedOnRemoteAgent(JenkinsRule j) throws Exception {
        FreeStyleBuild build = assertDeployed(j, true);

        JenkinsRule.WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(build.getUrl() + "deployedArtifacts/");

        HtmlAnchor download = page.getAnchorByText("hello.sh");
        assertNotNull(download, "Artifact filename should be a download link");
        assertTrue(
                page.asNormalizedText().contains("7 B"),
                "Remote artifact size should be displayed instead of Unavailable");
        assertTrue(
                !page.asNormalizedText().contains("Unavailable"),
                "Remote artifact metadata should be available");

        Page file = download.click();

        assertEquals(200, file.getWebResponse().getStatusCode());
        assertEquals("echo hi", file.getWebResponse().getContentAsString());
    }

    @Test
    void downloadingUnknownArtifactReturnsNotFound(JenkinsRule j) throws Exception {
        FreeStyleBuild build = assertDeployed(j, false);

        JenkinsRule.WebClient wc = j.createWebClient();
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);

        Page response = wc.goTo(
                build.getUrl() + "deployedArtifacts/download/artifact.999999/");

        assertEquals(404, response.getWebResponse().getStatusCode());
    }

    @Test
    void trimsBothDeploymentPathsAndEscapesNamesOnce(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("a&b.txt").write("text", "UTF-8");
                build.getWorkspace().child("report.log").write("log", "UTF-8");
                return true;
            }
        });
        String remote = " " + target + " ";
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder("*.txt", null, null, remote, false, false, false, false));
        ArtifactDeployerEntry logs = new ArtifactDeployerEntry("*.log", null, null, remote, false, false, false, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(logs), false));

        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertEquals("text", Files.readString(target.resolve("a&b.txt")));
        assertEquals("log", Files.readString(target.resolve("report.log")));
        HtmlPage page = j.createWebClient().goTo(build.getUrl() + "deployedArtifacts/");
        assertTrue(page.asNormalizedText().contains("a&b.txt"));
    }

    @Test
    void blankRemoteWithCleanUpFailsTheBuild(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("keep.txt").write("keep", "UTF-8");
                return true;
            }
        });
        ArtifactDeployerEntry entry = new ArtifactDeployerEntry("*.txt", null, null, "  ", false, true, false, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));

        FreeStyleBuild build = j.buildAndAssertStatus(Result.FAILURE, project);

        j.assertLogContains("The Remote File Location is empty", build);
        j.assertLogNotContains("have been copied", build);
    }

    @Test
    void deletedArtifactIsUnavailableAndCannotBeDownloaded(JenkinsRule j) throws Exception {
        FreeStyleBuild build = assertDeployed(j, false);

        Files.delete(target.resolve("sub").resolve("hello.sh"));

        JenkinsRule.WebClient wc = j.createWebClient();
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);

        HtmlPage page = wc.goTo(build.getUrl() + "deployedArtifacts/");

        assertTrue(
                page.asNormalizedText().contains("Unavailable"),
                "Deleted artifact should be displayed as unavailable");

        HtmlAnchor download = page.getAnchorByText("hello.sh");
        assertNotNull(download, "Artifact link should still be displayed");

        Page response = download.click();

        assertEquals(404, response.getWebResponse().getStatusCode());
    }

    @Test
    void flattenWarnsAboutFilesWithTheSameName(JenkinsRule j) throws Exception {
        FreeStyleBuild build = deployTwoFilesWithTheSameName(j, true);

        assertTrue(Files.exists(target.resolve("app.txt")), "The file was not deployed");
        j.assertLogContains(
                "WARNING: 'Flatten' is enabled and 2 files have the same target '" + target.resolve("app.txt")
                        + "', so only one of them is kept: x/app.txt, y/app.txt",
                build);
    }

    @Test
    void sameNameWithoutFlattenDoesNotWarn(JenkinsRule j) throws Exception {
        FreeStyleBuild build = deployTwoFilesWithTheSameName(j, false);

        assertEquals("from x", Files.readString(target.resolve("x").resolve("app.txt")));
        assertEquals("from y", Files.readString(target.resolve("y").resolve("app.txt")));
        j.assertLogNotContains("WARNING", build);
    }

    private FreeStyleBuild deployTwoFilesWithTheSameName(JenkinsRule j, boolean flatten) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("x/app.txt").write("from x", "UTF-8");
                build.getWorkspace().child("y/app.txt").write("from y", "UTF-8");
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/app.txt", null, null, target.toString(), flatten, false, false, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));
        return j.buildAndAssertSuccess(project);
    }

    private FreeStyleBuild assertDeployed(JenkinsRule j, boolean onAgent) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        if (onAgent) {
            project.setAssignedNode(j.createOnlineSlave());
        }
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                FilePath script = build.getWorkspace().child("sub/hello.sh");
                script.write("echo hi", "UTF-8");
                if (!Functions.isWindows()) {
                    script.chmod(0755);
                }
                return true;
            }
        });
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry("**/*.sh", null, null, target.toString(), false, false, false, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(entry), false));

        FreeStyleBuild build = j.buildAndAssertSuccess(project);

        Path deployed = target.resolve("sub").resolve("hello.sh");
        assertTrue(Files.exists(deployed), "The file was not deployed");
        assertEquals("echo hi", Files.readString(deployed));
        if (!Functions.isWindows()) {
            assertTrue(Files.isExecutable(deployed), "The executable permission was not preserved");
        }
        j.assertLogContains("have been copied", build);
        return build;
    }
}
