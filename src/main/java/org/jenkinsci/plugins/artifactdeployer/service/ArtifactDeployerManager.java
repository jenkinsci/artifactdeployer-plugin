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
import hudson.remoting.VirtualChannel;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerManager {

    private static final Logger LOGGER = Logger.getLogger(ArtifactDeployerManager.class.getName());

    /** Unix root, Windows drive letter or UNC share. */
    private static final Pattern ABSOLUTE_PATH = Pattern.compile("^(/|\\\\\\\\|[A-Za-z]:[\\\\/]).*");

    /**
     * Rejects remote locations that would deploy to, or clean up, an unintended directory.
     * A blank location resolves to the agent's working directory, so it is always refused.
     * A relative location is refused when the remote directory is cleaned up before deployment.
     *
     * @param outputPath   the remote location, after build variables are expanded
     * @param deleteRemote whether the remote directory is cleaned up before deployment
     */
    public void validateRemote(String outputPath, boolean deleteRemote) {
        if (outputPath == null || outputPath.trim().isEmpty()) {
            throw new ArtifactDeployerException(
                    "The Remote File Location is empty. Set it to the directory to deploy to.");
        }
        if (deleteRemote && !ABSOLUTE_PATH.matcher(outputPath.trim()).matches()) {
            throw new ArtifactDeployerException(String.format(
                    "The Remote File Location '%s' is not an absolute path. "
                            + "Use an absolute path when 'Clean-up remote directory before deployment' is enabled.",
                    outputPath));
        }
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
