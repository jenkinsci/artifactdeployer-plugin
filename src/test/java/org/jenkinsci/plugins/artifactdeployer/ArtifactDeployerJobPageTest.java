package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.matrix.AxisList;
import hudson.matrix.MatrixBuild;
import hudson.matrix.MatrixProject;
import hudson.matrix.TextAxis;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.BuildListener;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.io.IOException;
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

/** The job page links to the deployed artifacts only when there are some to show (#208). */
@WithJenkins
class ArtifactDeployerJobPageTest {

    @TempDir
    Path target;

    @Test
    void noLinkBeforeTheFirstSuccessfulBuild(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getPublishersList().add(publisher("*.txt"));
        assertNoLink(j, project);

        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                return false;
            }
        });
        j.buildAndAssertStatus(Result.FAILURE, project);
        assertNoLink(j, project);
    }

    @Test
    void noLinkWhenTheLastSuccessfulBuildDeployedNothing(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getPublishersList().add(publisher("*.none"));
        j.buildAndAssertSuccess(project);

        assertNoLink(j, project);
    }

    @Test
    void linksToTheArtifactsOfTheLastSuccessfulBuild(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(writeFile());
        project.getPublishersList().add(publisher("*.txt"));
        j.buildAndAssertSuccess(project);

        ArtifactDeployerProjectAction action = new ArtifactDeployerProjectAction(project);
        assertEquals("package.gif", action.getIconFileName());

        List<HtmlAnchor> links = deployedArtifactsLinks(j, project);
        assertFalse(links.isEmpty(), "the job page links to the deployed artifacts");
        for (HtmlAnchor link : links) {
            assertFalse(link.getHrefAttribute().contains("//deployedArtifacts"), link.getHrefAttribute());
            assertShowsTheArtifact(link);
        }
    }

    @Test
    void matrixJobLinksToTheArtifactsOfEachConfiguration(JenkinsRule j) throws Exception {
        MatrixProject project = j.jenkins.createProject(MatrixProject.class, "matrix");
        project.setAxes(new AxisList(new TextAxis("axis", "a", "b")));
        // Each configuration in its own folder: a file that is already in the remote location is not copied again.
        // The pattern does not match from the workspace of the matrix build, which holds those of the configurations.
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                String axis = build.getBuildVariables().get("axis");
                build.getWorkspace().child(axis + "/app.txt").write("content", "UTF-8");
                return true;
            }
        });
        project.getPublishersList().add(publisher("*/app.txt"));
        MatrixBuild build = j.buildAndAssertSuccess(project);
        assertEquals(2, build.getExactRuns().size());

        ArtifactDeployerProjectAction action = new ArtifactDeployerProjectAction(project);
        assertNull(action.getIconFileName(), "the matrix build itself has no artifacts to show");
        assertEquals(2, action.getLastSuccessfulRunsWithArtifacts().size());

        List<HtmlAnchor> links = deployedArtifactsLinks(j, project);
        assertEquals(2, links.size(), "one link per configuration");
        for (HtmlAnchor link : links) {
            assertFalse(link.getHrefAttribute().contains("lastSuccessfulBuild"), link.getHrefAttribute());
            assertShowsTheArtifact(link);
        }
    }

    @Test
    void matrixJobLinksOnlyToConfigurationsThatDeployedArtifacts(JenkinsRule j) throws Exception {
        MatrixProject project = j.jenkins.createProject(MatrixProject.class, "mixed");
        project.setAxes(new AxisList(new TextAxis("axis", "a", "b")));
        // Only configuration a writes a file, so b deploys nothing.
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                String axis = build.getBuildVariables().get("axis");
                if ("a".equals(axis)) {
                    build.getWorkspace().child(axis + "/app.txt").write("content", "UTF-8");
                }
                return true;
            }
        });
        project.getPublishersList().add(publisher("*/app.txt"));
        MatrixBuild build = j.buildAndAssertSuccess(project);
        assertEquals(2, build.getExactRuns().size());

        ArtifactDeployerProjectAction action = new ArtifactDeployerProjectAction(project);
        assertEquals(1, action.getLastSuccessfulRunsWithArtifacts().size());

        List<HtmlAnchor> links = deployedArtifactsLinks(j, project);
        assertEquals(1, links.size(), "only the configuration that deployed an artifact gets a link");
        HtmlAnchor link = links.get(0);
        assertTrue(link.getHrefAttribute().contains("axis=a"), link.getHrefAttribute());
        assertFalse(link.getHrefAttribute().contains("axis=b"), link.getHrefAttribute());
        assertShowsTheArtifact(link);
    }

    private ArtifactDeployerPublisher publisher(String includes) {
        ArtifactDeployerEntry entry =
                new ArtifactDeployerEntry(includes, null, null, target.toString(), false, false, false, false);
        return new ArtifactDeployerPublisher(List.of(entry), false);
    }

    private static TestBuilder writeFile() {
        return new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("app.txt").write("content", "UTF-8");
                return true;
            }
        };
    }

    private static void assertNoLink(JenkinsRule j, AbstractProject<?, ?> project) throws Exception {
        ArtifactDeployerProjectAction action = new ArtifactDeployerProjectAction(project);
        assertNull(action.getIconFileName(), "no link in the side panel");
        assertTrue(deployedArtifactsLinks(j, project).isEmpty(), "no link on the job page");
    }

    private static List<HtmlAnchor> deployedArtifactsLinks(JenkinsRule j, AbstractProject<?, ?> project)
            throws Exception {
        HtmlPage page = j.createWebClient().getPage(project);
        return page.getByXPath("//a[contains(@href, 'deployedArtifacts')]");
    }

    private static void assertShowsTheArtifact(HtmlAnchor link) throws IOException {
        Page page = link.click();
        assertEquals(200, page.getWebResponse().getStatusCode(), link.getHrefAttribute());
        assertTrue(page.getWebResponse().getContentAsString().contains("app.txt"), link.getHrefAttribute());
    }
}
