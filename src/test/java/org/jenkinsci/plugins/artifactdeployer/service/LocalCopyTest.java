package org.jenkinsci.plugins.artifactdeployer.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Functions;
import hudson.Util;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.apache.tools.ant.types.FileSet;
import org.jenkinsci.plugins.artifactdeployer.ArtifactDeployerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalCopyTest {

    @TempDir
    Path tempDir;

    @Test
    void copyAndGetNumbers_shouldCopyMatchingFiles() throws Exception {
        Path sourceDir = Files.createDirectories(tempDir.resolve("src"));
        Path targetDir = Files.createDirectories(tempDir.resolve("target"));
        Files.writeString(sourceDir.resolve("a.txt"), "alpha");
        Files.writeString(sourceDir.resolve("b.log"), "beta");

        FileSet fileSet = Util.createFileSet(sourceDir.toFile(), "**/*.txt", null);

        LocalCopy localCopy = new LocalCopy();
        List<File> copied = localCopy.copyAndGetNumbers(fileSet, false, targetDir.toFile());

        assertEquals(1, copied.size());
        assertTrue(Files.exists(targetDir.resolve("a.txt")));
        assertEquals("a.txt", copied.get(0).getName());
    }

    @Test
    void copyAndGetNumbers_whenTargetIsFile_shouldWrapBuildException() throws Exception {
        Path sourceDir = Files.createDirectories(tempDir.resolve("src2"));
        Path targetFile = Files.writeString(tempDir.resolve("target-file.txt"), "not a directory");
        Files.writeString(sourceDir.resolve("a.txt"), "alpha");

        FileSet fileSet = Util.createFileSet(sourceDir.toFile(), "**/*.txt", null);
        LocalCopy localCopy = new LocalCopy();

        ArtifactDeployerException exception = assertThrows(
                ArtifactDeployerException.class,
                () -> localCopy.copyAndGetNumbers(fileSet, false, targetFile.toFile()));

        assertEquals("Error on copying file.", exception.getMessage());
    }

    @Test
    void copyAndGetNumbers_withFlatten_shouldCopyFilesIntoTargetFlatly() throws Exception {
        Path sourceDir = Files.createDirectories(tempDir.resolve("src3"));
        Path subDir = Files.createDirectories(sourceDir.resolve("sub"));
        Path targetDir = Files.createDirectories(tempDir.resolve("target3"));
        Files.writeString(subDir.resolve("nested.txt"), "nested content");

        FileSet fileSet = Util.createFileSet(sourceDir.toFile(), "**/*.txt", null);
        LocalCopy localCopy = new LocalCopy();
        List<File> copied = localCopy.copyAndGetNumbers(fileSet, true, targetDir.toFile());

        assertEquals(1, copied.size());
        assertTrue(Files.exists(targetDir.resolve("nested.txt")));
        assertEquals("nested.txt", copied.get(0).getName());
    }

    @Test
    void findSameTargets_shouldGroupOnlyTheFilesWithTheSameName() throws Exception {
        Path sourceDir = tempDir.resolve("src4");
        writeFile(sourceDir, "y/app.txt");
        writeFile(sourceDir, "x/app.txt");
        writeFile(sourceDir, "x/other.txt");
        File target = tempDir.resolve("target4").toFile();

        FileSet fileSet = Util.createFileSet(sourceDir.toFile(), "**/*.txt", null);

        assertEquals(
                Map.of(new File(target, "app.txt"), List.of("x/app.txt", "y/app.txt")),
                LocalCopy.findSameTargets(fileSet, target));
    }

    @Test
    void findSameTargets_shouldFindFilesThatAreAlreadyUpToDate() throws Exception {
        Path sourceDir = tempDir.resolve("src5");
        writeFile(sourceDir, "x/app.txt");
        writeFile(sourceDir, "y/app.txt");
        File target = tempDir.resolve("target5").toFile();
        new LocalCopy().copy(Util.createFileSet(sourceDir.toFile(), "**/*.txt", null), true, target);

        FileSet fileSet = Util.createFileSet(sourceDir.toFile(), "**/*.txt", null);

        assertEquals(1, LocalCopy.findSameTargets(fileSet, target).size());
    }

    @Test
    void findSameTargets_shouldCompareNamesLikeThePlatform() throws Exception {
        Path sourceDir = tempDir.resolve("src6");
        writeFile(sourceDir, "x/App.txt");
        writeFile(sourceDir, "y/app.txt");

        FileSet fileSet = Util.createFileSet(sourceDir.toFile(), "**/*.txt", null);

        assertEquals(
                Functions.isWindows() ? 1 : 0,
                LocalCopy.findSameTargets(fileSet, tempDir.resolve("target6").toFile())
                        .size());
    }

    private static void writeFile(Path directory, String name) throws Exception {
        Path file = directory.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, name);
    }
}
