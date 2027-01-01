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

import hudson.FilePath;
import hudson.model.AbstractBuild;
import hudson.model.Item;
import hudson.remoting.VirtualChannel;
import jakarta.servlet.ServletException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.agents.ControllerToAgentFileCallable;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.verb.GET;

/**
 * @author Gregory Boissinot
 */
public class DeployedArtifactsResult {

    private static final Logger LOGGER = Logger.getLogger(DeployedArtifactsResult.class.getName());

    private static final String ARTIFACT_LINK_PREFIX = "/artifact.";

    private final ArtifactDeployerBuildAction artifactDeployerBuildAction;

    public DeployedArtifactsResult(ArtifactDeployerBuildAction artifactDeployerBuildAction) {
        this.artifactDeployerBuildAction = artifactDeployerBuildAction;
    }

    public AbstractBuild<?, ?> getOwner() {
        return artifactDeployerBuildAction.getOwner();
    }

    @SuppressWarnings("unused")
    public Collection<ArtifactDeployerVO> getAllArtifacts() {
        Map<Integer, List<ArtifactDeployerVO>> deployedArtifactsInfo =
                artifactDeployerBuildAction.getDeployedArtifactsInfo();

        Comparator<ArtifactDeployerVO> comparator = Comparator.comparing(
                ArtifactDeployerVO::getRemotePath,
                Comparator.nullsLast(String::compareTo));

        SortedSet<ArtifactDeployerVO> result = new TreeSet<>(comparator);

        if (deployedArtifactsInfo != null) {
            for (List<ArtifactDeployerVO> artifacts : deployedArtifactsInfo.values()) {
                if (artifacts != null) {
                    for (ArtifactDeployerVO artifact : artifacts) {
                        if (artifact != null) {
                            result.add(artifact);
                        }
                    }
                }
            }
        }

        return result;
    }

    /**
     * Gets metadata for a deployed artifact.
     * Metadata is unavailable when the file is missing or its agent cannot be reached.
     */
    @SuppressWarnings("unused")
    public ArtifactMetadata getArtifactMetadata(ArtifactDeployerVO artifact) {
        FilePath file = getArtifactFilePath(artifact);

        if (file == null) {
            return ArtifactMetadata.unavailable();
        }

        try {
            long[] metadata = file.act(new ArtifactMetadataFileCallable());

            if (metadata == null) {
                return ArtifactMetadata.unavailable();
            }

            return new ArtifactMetadata(
                    true,
                    formatSize(metadata[0]),
                    formatDate(metadata[1]));

        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Could not retrieve deployed artifact metadata.", e);
            return ArtifactMetadata.unavailable();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.log(Level.FINE, "Interrupted while retrieving deployed artifact metadata.", e);
            return ArtifactMetadata.unavailable();
        }
    }

    private FilePath getArtifactFilePath(ArtifactDeployerVO artifact) {
        if (artifact == null || artifact.getRemotePath() == null || getOwner() == null) {
            return null;
        }

        FilePath workspace = getOwner().getWorkspace();

        if (workspace == null) {
            return null;
        }

        return new FilePath(workspace.getChannel(), artifact.getRemotePath());
    }

    private String formatSize(long size) {
        if (size < 1024) {
            return size + " B";
        }

        double value = size;
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int unit = 0;

        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }

        return String.format(Locale.ENGLISH, "%.1f %s", value, units[unit]);
    }

    private String formatDate(long timestamp) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(timestamp));
    }

    @SuppressWarnings("unused")
    @GET
    public void doDownload(StaplerRequest2 request, StaplerResponse2 response)
            throws IOException, ServletException {

        AbstractBuild<?, ?> owner = getOwner();

        if (owner == null) {
            response.sendError(404);
            return;
        }

        owner.checkPermission(Item.READ);

        String restOfPath = request.getRestOfPath();

        if (restOfPath == null || !restOfPath.startsWith(ARTIFACT_LINK_PREFIX)) {
            response.sendError(404);
            return;
        }

        int id;

        try {
            id = Integer.parseInt(restOfPath.substring(ARTIFACT_LINK_PREFIX.length()));
        } catch (NumberFormatException e) {
            response.sendError(404);
            return;
        }

        ArtifactDeployerVO artifact = getArtifactDeployerVO(id);

        if (artifact == null) {
            response.sendError(404);
            return;
        }

        FilePath file = getArtifactFilePath(artifact);

        if (file == null) {
            response.sendError(503);
            return;
        }

        InputStream inputStream;
        long size;
        long lastModified;

        try {
            if (!file.exists() || file.isDirectory()) {
                response.sendError(404);
                return;
            }

            size = file.length();
            lastModified = file.lastModified();
            inputStream = file.read();
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Could not access deployed artifact for download.", e);
            response.sendError(503);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            response.sendError(503);
            return;
        }

        String fileName = artifact.getFileName();

        if (fileName == null || fileName.isBlank()) {
            fileName = file.getName();
        }

        fileName = fileName.replace("\"", "").replace("\r", "").replace("\n", "");

        response.setHeader("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
        response.serveFile(request, inputStream, lastModified, 0, size, fileName);
    }

    private ArtifactDeployerVO getArtifactDeployerVO(int id) {
        Map<Integer, List<ArtifactDeployerVO>> deployedArtifactsInfo =
                artifactDeployerBuildAction.getDeployedArtifactsInfo();

        if (deployedArtifactsInfo == null) {
            return null;
        }

        for (List<ArtifactDeployerVO> entryList : deployedArtifactsInfo.values()) {
            if (entryList == null) {
                continue;
            }

            for (ArtifactDeployerVO entry : entryList) {
                if (entry != null && entry.getId() == id) {
                    return entry;
                }
            }
        }

        return null;
    }

    /**
     * Reads artifact metadata on the node that owns the file.
     *
     * This class must be static so remoting does not serialize the enclosing
     * {@link DeployedArtifactsResult} instance.
     */
    private static final class ArtifactMetadataFileCallable implements ControllerToAgentFileCallable<long[]> {

        private static final long serialVersionUID = 1L;

        @Override
        public long[] invoke(File file, VirtualChannel channel) throws IOException {
            if (!file.exists() || file.isDirectory()) {
                return null;
            }

            return new long[] {
                    file.length(),
                    file.lastModified()
            };
        }
    }

    /**
     * Metadata displayed by the deployed artifacts page.
     */
    public static class ArtifactMetadata {

        private final boolean available;
        private final String size;
        private final String lastModified;

        private ArtifactMetadata(boolean available, String size, String lastModified) {
            this.available = available;
            this.size = size;
            this.lastModified = lastModified;
        }

        public static ArtifactMetadata unavailable() {
            return new ArtifactMetadata(false, null, null);
        }

        public boolean isAvailable() {
            return available;
        }

        public String getFormattedSize() {
            return size;
        }

        public String getLastModified() {
            return lastModified;
        }
    }
}
