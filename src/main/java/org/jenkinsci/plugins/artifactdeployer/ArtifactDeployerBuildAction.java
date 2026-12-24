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

import hudson.model.AbstractBuild;
import hudson.model.Action;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.kohsuke.stapler.StaplerProxy;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerBuildAction implements Action, StaplerProxy {

    private static final String URL_NAME = "deployedArtifacts";

    private AbstractBuild<?, ?> owner;

    private Map<Integer, List<ArtifactDeployerVO>> deployedArtifactsInfo =
            new HashMap<Integer, List<ArtifactDeployerVO>>();

    /** The directories each deployment created, by entry. Missing in builds saved by older versions. */
    private Map<Integer, List<String>> createdDirectories = new HashMap<Integer, List<String>>();

    /**
     * The entries (by id) of the post-build action that asked to delete their files with the build. Recorded when the
     * deployment runs, so that the deletion does not depend on where the entry is configured, or on the current
     * configuration of the job. {@code null} in builds saved by older versions.
     */
    private Set<Integer> publisherEntriesToDelete;

    /** Same as {@link #publisherEntriesToDelete}, for the entries of the build step. */
    private Set<Integer> builderEntriesToDelete;

    public void recordPublisherEntriesToDelete(Collection<Integer> entryIds) {
        if (publisherEntriesToDelete == null) {
            publisherEntriesToDelete = new HashSet<Integer>();
        }
        publisherEntriesToDelete.addAll(entryIds);
    }

    public void recordBuilderEntriesToDelete(Collection<Integer> entryIds) {
        if (builderEntriesToDelete == null) {
            builderEntriesToDelete = new HashSet<Integer>();
        }
        builderEntriesToDelete.addAll(entryIds);
    }

    /** @return the recorded entries, or {@code null} when this build did not record them (an older build) */
    public Set<Integer> getPublisherEntriesToDelete() {
        return publisherEntriesToDelete;
    }

    /** @return the recorded entries, or {@code null} when this build did not record them (an older build) */
    public Set<Integer> getBuilderEntriesToDelete() {
        return builderEntriesToDelete;
    }

    public void setCreatedDirectories(Map<Integer, List<String>> createdDirectories) {
        for (Map.Entry<Integer, List<String>> entry : createdDirectories.entrySet()) {
            append(getCreatedDirectories(), entry.getKey(), entry.getValue());
        }
    }

    public Map<Integer, List<String>> getCreatedDirectories() {
        if (createdDirectories == null) {
            createdDirectories = new HashMap<Integer, List<String>>();
        }
        return createdDirectories;
    }

    public void setArtifactsInfo(
            AbstractBuild<?, ?> owner, Map<Integer, List<ArtifactDeployerVO>> deployedArtifactsInfo) {
        this.owner = owner;
        for (Map.Entry<Integer, List<ArtifactDeployerVO>> entry : deployedArtifactsInfo.entrySet()) {
            append(this.deployedArtifactsInfo, entry.getKey(), entry.getValue());
        }
    }

    /**
     * Records what a deployment did for an entry. Entries with the same settings have the same id, so what an earlier
     * one of the build recorded is kept.
     */
    static <T> void append(Map<Integer, List<T>> recorded, Integer entryId, List<T> added) {
        recorded.merge(entryId, added, (before, after) -> {
            List<T> all = new ArrayList<T>(before);
            all.addAll(after);
            return all;
        });
    }

    public AbstractBuild<?, ?> getOwner() {
        return owner;
    }

    public Map<Integer, List<ArtifactDeployerVO>> getDeployedArtifactsInfo() {
        return this.deployedArtifactsInfo;
    }

    public int getDeployedArtifactsCount() {
        int count = 0;
        for (List<ArtifactDeployerVO> artifactDeployerVOs : deployedArtifactsInfo.values()) {
            count += artifactDeployerVOs.size();
        }
        return count;
    }

    public String getIconFileName() {
        return "package.gif";
    }

    public String getDisplayName() {
        return "Deployed Build Artifacts";
    }

    public String getUrlName() {
        return URL_NAME;
    }

    public Object getTarget() {
        return new DeployedArtifactsResult(this);
    }
}
