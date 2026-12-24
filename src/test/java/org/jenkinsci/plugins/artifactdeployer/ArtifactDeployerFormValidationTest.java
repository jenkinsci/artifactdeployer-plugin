package org.jenkinsci.plugins.artifactdeployer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.Descriptor;
import hudson.model.FreeStyleProject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The Basedir field is next to Artifacts to deploy and Excludes, so the validation of these two fields has to send it
 * (#206).
 */
@WithJenkins
class ArtifactDeployerFormValidationTest {

    @TempDir
    Path target;

    @Test
    void includesAndExcludesChecksDependOnTheBasedirNextToThem(JenkinsRule j) {
        List<Descriptor<?>> descriptors = List.of(
                j.jenkins.getDescriptorByType(ArtifactDeployerBuilder.DescriptorImpl.class),
                j.jenkins.getDescriptorByType(ArtifactDeployerPublisher.ArtifactDeployerDescriptor.class));
        for (Descriptor<?> descriptor : descriptors) {
            assertEquals("basedir", descriptor.getCheckMethod("includes").getDependsOn());
            assertEquals("basedir", descriptor.getCheckMethod("excludes").getDependsOn());
        }
    }

    @Test
    void configPageChecksTheArtifactsInsideTheBasedir(JenkinsRule j) throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                build.getWorkspace().child("sub/a.txt").write("content", "UTF-8");
                return true;
            }
        });
        String remote = target.toString();
        project.getBuildersList()
                .add(new ArtifactDeployerBuilder("a.txt", "sub", null, remote, false, false, false, false));
        ArtifactDeployerEntry inBasedir =
                new ArtifactDeployerEntry("a.txt", "sub", null, remote, false, false, false, false);
        // Shows that the validation ran: this one has nothing to match.
        ArtifactDeployerEntry missing =
                new ArtifactDeployerEntry("missing.txt", "sub", null, remote, false, false, false, false);
        project.getPublishersList().add(new ArtifactDeployerPublisher(List.of(inBasedir, missing), false));
        j.buildAndAssertSuccess(project);

        JenkinsRule.WebClient wc = j.createWebClient();
        HtmlPage page = wc.getPage(project, "configure");
        wc.waitForBackgroundJavaScript(5000);
        // Jenkins shows the messages with typographic quotes.
        String text = page.asNormalizedText().replace('\u2018', '\'').replace('\u2019', '\'');

        assertTrue(text.contains("'missing.txt' doesn't match anything"), text);
        assertFalse(text.contains("'a.txt' doesn't match anything"), text);
    }
}
