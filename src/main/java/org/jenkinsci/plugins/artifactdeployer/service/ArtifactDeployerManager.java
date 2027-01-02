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
package org.jenkinsci.plugins.artifactdeployer.service;

import hudson.FilePath;
import hudson.Util;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.remoting.VirtualChannel;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.IntPredicate;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import jenkins.MasterToSlaveFileCallable;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerBuildAction;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerVO;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerManager {

    private static final Logger LOGGER = Logger.getLogger(ArtifactDeployerManager.class.getName());

    /** How many remote paths are listed when they could not be deleted, so that the log stays readable. */
    private static final int MAX_LISTED_PATHS = 20;

    private static final Map<AbstractProject<?, ?>, ReadWriteLock> LOCKS =
            new WeakHashMap<AbstractProject<?, ?>, ReadWriteLock>();

    /**
     * The lock to hold from before a build copies its files until it has recorded them. Until then the deletion of an
     * older build can't know that they belong to a later one, so it waits. Jenkins discards the old builds in the
     * background, also while the next build is running. The builds of a job can still deploy at the same time.
     *
     * <p>The lock is per job. It does not cover another job that deploys to the same remote location.
     */
    public static Lock deploymentLock(AbstractBuild<?, ?> build) {
        return lockOf(build).readLock();
    }

    private static ReadWriteLock lockOf(AbstractBuild<?, ?> build) {
        synchronized (LOCKS) {
            return LOCKS.computeIfAbsent(build.getProject(), project -> new ReentrantReadWriteLock());
        }
    }

    public static FilePath requireWorkspace(FilePath workspace) {
        if (workspace == null) {
            throw new ArtifactDeployerException("Cannot deploy artifacts because the build workspace is unavailable.");
        }
        return workspace;
    }

    /** Unix root, Windows drive letter or UNC share. */
    private static final Pattern ABSOLUTE_PATH = Pattern.compile("^(/|\\\\\\\\|[A-Za-z]:[\\\\/]).*");

    /**
     * Rejects remote locations that would deploy to, or clean up, an unintended directory.
     * A blank location resolves to the agent's working directory, so it is always refused.
     * A relative location, or the root of a file system, is refused when the remote directory is cleaned up before
     * deployment.
     *
     * @param outputPath   the remote location, after build variables are expanded
     * @param deleteRemote whether the remote directory is cleaned up before deployment
     */
    public void validateRemote(String outputPath, boolean deleteRemote) {
        validatedRemote(outputPath, deleteRemote);
    }

    /** Returns the exact directory to use for both deployment and cleanup. */
    public String validatedRemote(String remote, boolean deleteRemote) {
        String outputPath = remote == null ? "" : remote.trim();
        if (outputPath.isEmpty()) {
            throw new ArtifactDeployerException(
                    "The Remote File Location is empty. Set it to the directory to deploy to.");
        }
        if (deleteRemote && !ABSOLUTE_PATH.matcher(outputPath).matches()) {
            throw new ArtifactDeployerException(String.format(
                    "The Remote File Location '%s' is not an absolute path. "
                            + "Use an absolute path when 'Clean-up remote directory before deployment' is enabled.",
                    outputPath));
        }
        if (deleteRemote && isFileSystemRoot(outputPath)) {
            throw new ArtifactDeployerException(String.format(
                    "The Remote File Location '%s' is the root of a file system. "
                            + "Use a directory below it when 'Clean-up remote directory before deployment' is enabled.",
                    outputPath));
        }
        return outputPath;
    }

    /**
     * Whether an absolute path resolves to a Unix root, a Windows drive or a UNC share. Only the text is checked, with
     * the rules of both systems, because the agent can run on another one than the controller.
     */
    private static boolean isFileSystemRoot(String path) {
        String[] names = Arrays.stream(path.split("[/\\\\]"))
                .filter(name -> !name.isEmpty())
                .toArray(String[]::new);
        int rootNames = 0;
        if (names.length > 0 && names[0].matches("[A-Za-z]:")) {
            rootNames = 1;
        } else if (path.matches("[/\\\\]{2}.*")) {
            // The server and the share, which follow \\?\UNC in an extended path. In \\?\C:, the drive is the share.
            boolean extendedUnc = names.length > 1 && names[0].matches("[?.]") && names[1].equalsIgnoreCase("UNC");
            rootNames = extendedUnc ? 4 : 2;
        }
        int depth = 0;
        for (int i = rootNames; i < names.length; i++) {
            if (names[i].equals("..")) {
                depth = Math.max(0, depth - 1);
            } else if (!names[i].matches("[. ]+")) {
                // Windows ignores a name made of dots and spaces only.
                depth++;
            }
        }
        return depth == 0;
    }

    /** Deletes the contents of the remote directory, unless it is a link to the root of a file system. */
    public void cleanUp(FilePath remote) throws IOException, InterruptedException {
        checkNotLinkToRoot(remote);
        remote.deleteContents();
    }

    /** {@link #validatedRemote} only sees the text of the path, so links are followed here, where the directory is. */
    void checkNotLinkToRoot(FilePath remote) throws IOException, InterruptedException {
        String realPath = remote.act(new RealPath());
        if (isFileSystemRoot(realPath)) {
            throw new ArtifactDeployerException(String.format(
                    "The Remote File Location '%s' leads to '%s', the root of a file system. "
                            + "Use a directory below it when 'Clean-up remote directory before deployment' is enabled.",
                    remote.getRemote(), realPath));
        }
    }

    /** The path of a directory once its symbolic links and Windows junctions are followed. */
    static final class RealPath extends MasterToSlaveFileCallable<String> {

        private static final long serialVersionUID = 1L;

        @Override
        public String invoke(File directory, VirtualChannel channel) throws IOException {
            return directory.toPath().toRealPath().toString();
        }
    }

    /**
     * Deletes what a build deployed for the given entries: the files, the folders that became empty because of it,
     * and the folders the deployment created. It is used when the build is deleted.
     *
     * <p>A folder is only removed when it is empty, and never one above the remote location of the deployment, which
     * is not ours. When the build did not record its folders (builds saved by older versions), the remote location is
     * unknown, so only the folder that held each file is considered.
     *
     * <p>What a later build of the job deployed to the same path belongs to that build, so it is kept. When one is
     * deploying right now, this waits until it has recorded its files. A file that this build did not have to copy,
     * because it was unchanged, is also kept for the earlier builds that deployed it. So is what another entry of this
     * build deployed to the same path, when that entry keeps its files.
     *
     * @param build        the build that is being deleted
     * @param action       what the build recorded about its deployments
     * @param entryIds     the entries whose deployment has to be deleted
     */
    public void deleteDeployedEntries(
            AbstractBuild<?, ?> build, ArtifactDeployerBuildAction action, Collection<Integer> entryIds) {
        if (entryIds.isEmpty()) {
            return;
        }
        FilePath workspace = build.getWorkspace();
        if (workspace == null) {
            warnArtifactsLeft(build, action, entryIds);
            return;
        }
        Lock lock = lockOf(build).writeLock();
        lock.lock();
        try {
            deleteDeployedEntries(build, action, entryIds, workspace.getChannel());
        } finally {
            lock.unlock();
        }
    }

    private void deleteDeployedEntries(
            AbstractBuild<?, ?> build,
            ArtifactDeployerBuildAction action,
            Collection<Integer> entryIds,
            VirtualChannel channel) {
        Map<Integer, List<ArtifactDeployerVO>> info = action.getDeployedArtifactsInfo();
        Set<String> kept = remotePathsToKeep(build, action, entryIds);
        // Only needed for unchanged files, because it loads the earlier builds.
        Set<String> earlier =
                hasUnchangedFiles(info) ? remotePathsOfOtherBuilds(build, AbstractBuild::getPreviousBuild) : Set.of();
        for (Integer entryId : entryIds) {
            List<String> createdDirectories = action.getCreatedDirectories().get(entryId);

            List<ArtifactDeployerVO> files = info == null ? null : info.get(entryId);
            if (files != null) {
                for (ArtifactDeployerVO file : files) {
                    if (!kept.contains(file.getRemotePath())
                            && (file.isDeployed() || !earlier.contains(file.getRemotePath()))) {
                        deleteFileAndEmptyParents(
                                channel,
                                file.getRemotePath(),
                                remoteRoot(createdDirectories, file.getRemotePath()),
                                kept);
                    }
                }
            }

            // Last, because a directory is only deleted when it is empty.
            if (createdDirectories != null) {
                List<String> directories = new ArrayList<String>(createdDirectories);
                directories.removeAll(kept);
                deleteEmptyDirectories(channel, directories);
            }
        }
    }

    private static boolean hasUnchangedFiles(Map<Integer, List<ArtifactDeployerVO>> info) {
        return info != null && info.values().stream().flatMap(List::stream).anyMatch(file -> !file.isDeployed());
    }

    /**
     * The files and folders that don't only belong to the deleted entries: the later builds of the job deployed them,
     * or an entry of this build that keeps its files.
     */
    private static Set<String> remotePathsToKeep(
            AbstractBuild<?, ?> build, ArtifactDeployerBuildAction action, Collection<Integer> entryIds) {
        Set<String> remotePaths = remotePathsOfLaterBuilds(build);
        Set<Integer> publisherEntries = action.getPublisherEntriesToDelete();
        Set<Integer> builderEntries = action.getBuilderEntriesToDelete();
        if (publisherEntries == null && builderEntries == null) {
            // Saved by an older version, so it is unknown which entries keep their files.
            return remotePaths;
        }
        // The build step and the post-build action are deleted one after the other, so look at the entries of both.
        Set<Integer> deleted = new HashSet<Integer>(entryIds);
        if (publisherEntries != null) {
            deleted.addAll(publisherEntries);
        }
        if (builderEntries != null) {
            deleted.addAll(builderEntries);
        }
        addRemotePaths(remotePaths, action, entryId -> !deleted.contains(entryId));
        return remotePaths;
    }

    /** The files and folders that the later builds of the job deployed, as they recorded them. */
    private static Set<String> remotePathsOfLaterBuilds(AbstractBuild<?, ?> build) {
        return remotePathsOfOtherBuilds(build, AbstractBuild::getNextBuild);
    }

    private static Set<String> remotePathsOfOtherBuilds(
            AbstractBuild<?, ?> build, UnaryOperator<AbstractBuild<?, ?>> next) {
        Set<String> remotePaths = new HashSet<String>();
        for (AbstractBuild<?, ?> other = next.apply(build); other != null; other = next.apply(other)) {
            ArtifactDeployerBuildAction action = other.getAction(ArtifactDeployerBuildAction.class);
            if (action != null) {
                addRemotePaths(remotePaths, action, entryId -> true);
            }
        }
        return remotePaths;
    }

    /** Adds the files and folders that a build recorded for the selected entries. */
    private static void addRemotePaths(
            Set<String> remotePaths, ArtifactDeployerBuildAction action, IntPredicate isSelected) {
        Map<Integer, List<ArtifactDeployerVO>> info = action.getDeployedArtifactsInfo();
        if (info != null) {
            info.forEach((entryId, files) -> {
                if (isSelected.test(entryId)) {
                    files.forEach(file -> remotePaths.add(file.getRemotePath()));
                }
            });
        }
        action.getCreatedDirectories().forEach((entryId, directories) -> {
            if (isSelected.test(entryId)) {
                remotePaths.addAll(directories);
            }
        });
    }

    /**
     * The remote paths are only reachable through the node that ran the build. Without its workspace, for instance when
     * that node no longer exists or is offline, nothing is deleted: the same path may mean something else on another
     * node. The paths are logged so that they can be removed by hand.
     */
    private static void warnArtifactsLeft(
            AbstractBuild<?, ?> build, ArtifactDeployerBuildAction action, Collection<Integer> entryIds) {
        Map<Integer, List<ArtifactDeployerVO>> info = action.getDeployedArtifactsInfo();
        Set<String> remotePaths = new LinkedHashSet<String>();
        for (Integer entryId : entryIds) {
            List<ArtifactDeployerVO> files = info == null ? null : info.get(entryId);
            if (files != null) {
                for (ArtifactDeployerVO file : files) {
                    if (file.getRemotePath() != null) {
                        remotePaths.add(file.getRemotePath());
                    }
                }
            }
            List<String> createdDirectories = action.getCreatedDirectories().get(entryId);
            if (createdDirectories != null) {
                remotePaths.addAll(createdDirectories);
            }
        }
        // They also belong to a later build or to an entry that keeps its files, so don't suggest to remove them.
        remotePaths.removeAll(remotePathsToKeep(build, action, entryIds));
        if (remotePaths.isEmpty()) {
            return;
        }
        StringBuilder message = new StringBuilder(String.format(
                "Can't delete the remote artifacts of %s because its workspace is unavailable, for instance because "
                        + "the node that ran it no longer exists or is offline. %d remote path(s) were left:",
                build.getFullDisplayName(), remotePaths.size()));
        int listed = 0;
        for (String remotePath : remotePaths) {
            if (listed == MAX_LISTED_PATHS) {
                message.append(String.format("%n  ... and %d more", remotePaths.size() - listed));
                break;
            }
            message.append(String.format("%n  %s", remotePath));
            listed++;
        }
        LOGGER.log(Level.WARNING, message.toString());
    }

    private void deleteFileAndEmptyParents(
            VirtualChannel channel, String remotePath, String remoteRoot, Set<String> kept) {
        FilePath file = new FilePath(channel, remotePath);
        try {
            if (file.exists()) {
                file.deleteRecursive();
            }
            FilePath parent = file.getParent();
            if (remoteRoot == null) {
                // The remote location is unknown, so the immediate folder is the only one known to be ours.
                if (parent != null
                        && !kept.contains(parent.getRemote())
                        && parent.exists()
                        && parent.list().isEmpty()) {
                    parent.delete();
                }
                return;
            }
            while (parent != null
                    && !kept.contains(parent.getRemote())
                    && isInside(remoteRoot, parent.getRemote())
                    && parent.list().isEmpty()) {
                parent.delete();
                parent = parent.getParent();
            }
        } catch (IOException ioe) {
            LOGGER.log(Level.SEVERE, "Error when deleting artifacts.", ioe);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            LOGGER.log(Level.SEVERE, "Error when deleting artifacts.", ie);
        }
    }

    /**
     * The remote location of a file is the folder that holds all the others its deployment created, so the shortest
     * path above the file. An entry can have several ones, when it is used twice in a build and a build variable of
     * its remote location changed in between.
     *
     * @return the remote location, or {@code null} when the build did not record its folders
     */
    private static String remoteRoot(Collection<String> directories, String remotePath) {
        if (directories == null) {
            return null;
        }
        String shortest = null;
        for (String directory : directories) {
            if (isInside(directory, remotePath) && (shortest == null || directory.length() < shortest.length())) {
                shortest = directory;
            }
        }
        return shortest;
    }

    /** @return whether {@code path} is below {@code root}, not {@code root} itself, for / and \ separators */
    static boolean isInside(String root, String path) {
        String normalizedRoot = root;
        while (normalizedRoot.length() > 1 && (normalizedRoot.endsWith("/") || normalizedRoot.endsWith("\\"))) {
            normalizedRoot = normalizedRoot.substring(0, normalizedRoot.length() - 1);
        }
        if (path.length() <= normalizedRoot.length() || !path.startsWith(normalizedRoot)) {
            return false;
        }
        if (normalizedRoot.endsWith("/") || normalizedRoot.endsWith("\\")) {
            // The root of the file system keeps its separator, so what follows is already a name.
            return true;
        }
        char next = path.charAt(normalizedRoot.length());
        return next == '/' || next == '\\';
    }

    /**
     * Deletes the given directories, but only the ones that are empty. The deepest ones go first, so a directory can
     * be deleted after its own empty sub-directories. A directory that still has content, for instance because the
     * remote location is shared with something else, is left alone.
     *
     * @param channel     where the directories are, the controller or an agent
     * @param directories absolute paths of the directories created by a deployment
     */
    public void deleteEmptyDirectories(VirtualChannel channel, Collection<String> directories) {
        List<String> deepestFirst = new ArrayList<String>(new LinkedHashSet<String>(directories));
        deepestFirst.sort(Comparator.comparingInt(String::length).reversed());
        for (String directory : deepestFirst) {
            try {
                FilePath path = new FilePath(channel, directory);
                if (path.isDirectory() && path.list().isEmpty()) {
                    path.delete();
                }
            } catch (IOException ioe) {
                LOGGER.log(Level.WARNING, "Can't delete the directory " + directory, ioe);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Whether the basedir holds at least one file that the patterns select. */
    public boolean hasFilesToDeploy(FilePath basedir, String includes, String excludes)
            throws IOException, InterruptedException {
        return basedir.act(new HasFiles(includes, excludes));
    }

    private static final class HasFiles extends MasterToSlaveFileCallable<Boolean> {

        private static final long serialVersionUID = 1L;

        private final String includes;

        private final String excludes;

        private HasFiles(String includes, String excludes) {
            this.includes = includes;
            this.excludes = excludes;
        }

        @Override
        public Boolean invoke(File basedir, VirtualChannel channel) {
            return Util.createFileSet(basedir, includes, excludes).size() > 0;
        }
    }

    public FilePath getBasedirFilePath(FilePath ws, String basedirField) {
        if (basedirField == null) {
            return ws;
        }
        FilePath basedirFilePath = ws.child(basedirField);
        try {
            if (!basedirFilePath.exists()) {
                throw new ArtifactDeployerException(
                        String.format("The basedir path '%s' from the workspace doesn't exist.", basedirField));
            }
        } catch (IOException ioe) {
            throw new ArtifactDeployerException(ioe);
        } catch (InterruptedException ae) {
            throw new ArtifactDeployerException(ae);
        }
        return basedirFilePath;
    }
}
