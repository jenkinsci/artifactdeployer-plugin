/**
 * The MIT License
 * Copyright (c) 2014 Gregory Boissinot and all contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.jenkinsci.plugins.artifactdeployer;

import hudson.matrix.MatrixBuild;
import hudson.matrix.MatrixRun;
import hudson.model.AbstractProject;
import hudson.model.Action;
import hudson.model.Run;
import java.util.ArrayList;
import java.util.List;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerProjectAction implements Action {

    private static final String URL_NAME = "lastSuccessfulBuild/deployedArtifacts";

    private final AbstractProject<?, ?> project;

    public ArtifactDeployerProjectAction(AbstractProject<?, ?> project) {
        this.project = project;
    }

    /** No link in the side panel when the last successful build has no deployed artifacts to show. */
    public String getIconFileName() {
        return getLastSuccessfulBuildWithArtifacts() != null ? "package.gif" : null;
    }

    public String getDisplayName() {
        return "Last Successful Deployed Artifacts";
    }

    public String getUrlName() {
        return URL_NAME;
    }

    /** @return the last successful build, or {@code null} when there is none or it has no deployed artifacts */
    public Run<?, ?> getLastSuccessfulBuildWithArtifacts() {
        Run<?, ?> build = project.getLastSuccessfulBuild();
        return hasDeployedArtifacts(build) ? build : null;
    }

    /**
     * On a matrix job, the artifacts are recorded on the run of each configuration, not on the build of the job.
     *
     * @return the runs of the last successful build that have deployed artifacts, empty for other jobs
     */
    public List<Run<?, ?>> getLastSuccessfulRunsWithArtifacts() {
        List<Run<?, ?>> runs = new ArrayList<Run<?, ?>>();
        Run<?, ?> build = project.getLastSuccessfulBuild();
        if (build instanceof MatrixBuild) {
            for (MatrixRun run : ((MatrixBuild) build).getExactRuns()) {
                if (hasDeployedArtifacts(run)) {
                    runs.add(run);
                }
            }
        }
        return runs;
    }

    private static boolean hasDeployedArtifacts(Run<?, ?> build) {
        if (build == null) {
            return false;
        }
        ArtifactDeployerBuildAction action = build.getAction(ArtifactDeployerBuildAction.class);
        return action != null && action.getDeployedArtifactsCount() > 0;
    }
}
