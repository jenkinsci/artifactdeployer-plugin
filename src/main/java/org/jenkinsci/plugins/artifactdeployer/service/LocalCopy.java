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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.tools.ant.BuildException;
import org.apache.tools.ant.taskdefs.Copy;
import org.apache.tools.ant.types.FileSet;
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

        private final List<File> directories;

        Result(List<File> files, List<File> directories) {
            this.files = files;
            this.directories = directories;
        }

        public List<File> getFiles() {
            return files;
        }

        public List<File> getDirectories() {
            return directories;
        }
    }

    /** The copy failed. The result is what it planned to put in the target, part of it may not have been copied. */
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

    public List<File> copyAndGetNumbers(FileSet fileSet, boolean flatten, File target)
            throws ArtifactDeployerException {
        return copy(fileSet, flatten, target).getFiles();
    }

    public Result copy(FileSet fileSet, boolean flatten, File target) throws ArtifactDeployerException {

        class CopyImpl extends Copy {

            private final List<File> deployedFiles = new ArrayList<File>();

            private final List<File> deployedDirectories = new ArrayList<File>();

            public CopyImpl() {
                setProject(new org.apache.tools.ant.Project());
            }

            @Override
            protected void doFileOperations() {
                for (String[] targets : fileCopyMap.values()) {
                    for (String f : targets) {
                        deployedFiles.add(new File(f));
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
                    new Result(copyTask.getDeployedFiles(), copyTask.getDeployedDirectories()));
        }
        return new Result(copyTask.getDeployedFiles(), copyTask.getDeployedDirectories());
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
