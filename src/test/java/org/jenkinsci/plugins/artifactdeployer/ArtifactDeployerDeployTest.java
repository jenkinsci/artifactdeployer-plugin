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
        HtmlAnchor download = page.getAnchorByText("download");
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
