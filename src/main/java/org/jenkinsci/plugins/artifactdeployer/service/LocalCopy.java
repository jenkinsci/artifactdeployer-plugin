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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.tools.ant.BuildException;
import org.apache.tools.ant.DirectoryScanner;
import org.apache.tools.ant.taskdefs.Copy;
import org.apache.tools.ant.types.FileSet;
import org.apache.tools.ant.util.FileUtils;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;

/**
 * @author Gregory Boissinot
 */
public class LocalCopy {

    private static final Logger LOGGER = Logger.getLogger(LocalCopy.class.getName());

    /** The files and the directories that one copy put in the target. */
    public static final class Result implements java.io.Serializable {

        private static final long serialVersionUID = 1L;

        private final List<File> files;

        private final List<File> unchangedFiles;

        private final List<File> directories;

        Result(List<File> files, List<File> unchangedFiles, List<File> directories) {
            this.files = files;
            this.unchangedFiles = unchangedFiles;
            this.directories = directories;
        }

        /** The files that were written. */
        public List<File> getFiles() {
            return files;
        }

        /** The files that did not have to be written, because an earlier copy of the same file is in the target. */
        public List<File> getUnchangedFiles() {
            return unchangedFiles;
        }

        public List<File> getDirectories() {
            return directories;
        }
    }

    /**
     * The copy failed. The result is what it planned to put in the target, part of it may not have been copied. It
     * leaves out what was already in the target before, which may be still the old content.
     */
    public static final class CopyFailedException extends ArtifactDeployerException {

        private static final long serialVersionUID = 1L;

        private final Result partialResult;

        CopyFailedException(String message, Throwable cause, Result partialResult) {
            super(message, cause);
            this.partialResult = partialResult;
        }

        public Result getPartialResult() {
            return partialResult;
        }
    }

    /**
     * Finds the source files that a flattened copy puts in the same target, because they have the same name in
     * different folders. Only one file of each group can be kept.
     *
     * <p>It looks at all the matching source files and not only at the ones Ant is about to copy, because Ant leaves
     * out the files that are already up to date in the target.
     *
     * @return the paths of the source files, relative to the base directory and sorted, by common target
     */
    static Map<File, List<String>> findSameTargets(FileSet fileSet, File target) {
        // File compares the paths like the platform does, so App.txt and app.txt are the same target on Windows.
        Map<File, List<String>> sourcesByTarget = new LinkedHashMap<File, List<String>>();
        for (String source : fileSet.getDirectoryScanner().getIncludedFiles()) {
            File targetFile = new File(target, new File(source).getName());
            sourcesByTarget
                    .computeIfAbsent(targetFile, key -> new ArrayList<String>())
                    .add(source.replace(File.separatorChar, '/'));
        }
        sourcesByTarget.values().removeIf(sources -> sources.size() < 2);
        sourcesByTarget.values().forEach(Collections::sort);
        return sourcesByTarget;
    }

    public List<File> copyAndGetNumbers(FileSet fileSet, boolean flatten, File target)
            throws ArtifactDeployerException {
        return copy(fileSet, flatten, target).getFiles();
    }

    public Result copy(FileSet fileSet, boolean flatten, File target) throws ArtifactDeployerException {

        class CopyImpl extends Copy {

            private final List<File> deployedFiles = new ArrayList<File>();

            private final List<File> deployedDirectories = new ArrayList<File>();

            /** The targets that were already there before this copy: an earlier deployment put them. */
            private final List<File> alreadyThere = new ArrayList<File>();

            public CopyImpl() {
                setProject(new org.apache.tools.ant.Project());
            }

            @Override
            protected void doFileOperations() {
                for (String[] targets : fileCopyMap.values()) {
                    for (String f : targets) {
                        File target = new File(f);
                        deployedFiles.add(target);
                        if (target.exists()) {
                            alreadyThere.add(target);
                        }
                    }
                }
                // The empty folders are created too, so they have to be known to be removed with the build.
                for (String[] targets : dirCopyMap.values()) {
                    for (String d : targets) {
                        deployedDirectories.add(new File(d));
                    }
                }
                super.doFileOperations();
                for (Map.Entry<String, String[]> copied : fileCopyMap.entrySet()) {
                    for (String f : copied.getValue()) {
                        copyPosixPermissions(new File(copied.getKey()).toPath(), new File(f).toPath());
                    }
                }
            }

            public List<File> getDeployedFiles() {
                return deployedFiles;
            }

            /**
             * The files this copy planned to write, without the ones that were already there. When the copy fails, those
             * may be still the old ones, from an earlier deployment, and the build must not delete them.
             */
            public List<File> getDeployedFilesThatWereNotThere() {
                List<File> files = new ArrayList<File>(deployedFiles);
                files.removeAll(alreadyThere);
                return files;
            }

            public List<File> getDeployedDirectories() {
                return deployedDirectories;
            }
        }

        CopyImpl copyTask = new CopyImpl();
        copyTask.setTodir(target);
        copyTask.addFileset(fileSet);
        // Do not overwrite file: the plugin has the delete content directory previously
        copyTask.setOverwrite(false);
        copyTask.setIncludeEmptyDirs(true);
        copyTask.setFlatten(flatten);
        copyTask.setPreserveLastModified(true);

        try {
            copyTask.execute();
        } catch (BuildException be) {
            throw new CopyFailedException(
                    "Error on copying file.",
                    be,
                    new Result(
                            copyTask.getDeployedFilesThatWereNotThere(), List.of(), copyTask.getDeployedDirectories()));
        }
        Set<File> unchangedFiles = findUnchangedFiles(fileSet, flatten, target);
        copyTask.getDeployedFiles().forEach(unchangedFiles::remove);
        return new Result(
                copyTask.getDeployedFiles(), new ArrayList<File>(unchangedFiles), copyTask.getDeployedDirectories());
    }

    /**
     * Finds the targets that are the same as their source file. The copy keeps the modification time, so a file with
     * the size and the time of the source is an earlier copy of it. Ant also skips a file when the one in the target is
     * newer, but that one is something else.
     */
    private static Set<File> findUnchangedFiles(FileSet fileSet, boolean flatten, File target) {
        long granularity = FileUtils.getFileUtils().getFileTimestampGranularity();
        DirectoryScanner scanner = fileSet.getDirectoryScanner();
        Set<File> unchangedFiles = new LinkedHashSet<File>();
        for (String name : scanner.getIncludedFiles()) {
            File source = new File(scanner.getBasedir(), name);
            File targetFile = new File(target, flatten ? source.getName() : name);
            if (targetFile.isFile()
                    && targetFile.length() == source.length()
                    && Math.abs(targetFile.lastModified() - source.lastModified()) <= granularity) {
                unchangedFiles.add(targetFile);
            }
        }
        return unchangedFiles;
    }

    /**
     * Copies the POSIX permissions of {@code source} to {@code target}, so that executable files stay executable.
     * Does nothing on file systems without POSIX permissions, such as on Windows.
     */
    static void copyPosixPermissions(Path source, Path target) {
        if (Files.getFileAttributeView(source, PosixFileAttributeView.class) == null
                || Files.getFileAttributeView(target, PosixFileAttributeView.class) == null) {
            return;
        }
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(source);
            Files.setPosixFilePermissions(target, permissions);
        } catch (IOException | UnsupportedOperationException e) {
            LOGGER.log(Level.FINE, "Could not copy the permissions of " + source + " to " + target, e);
        }
    }
}
