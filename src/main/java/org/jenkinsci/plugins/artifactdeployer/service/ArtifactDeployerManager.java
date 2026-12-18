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
import java.io.IOException;
import java.util.regex.Pattern;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;

/**
 * @author Gregory Boissinot
 */
public class ArtifactDeployerManager {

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
