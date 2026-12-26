package pro.gravit.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pro.gravit.launcher.core.hasher.HashedDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HashedDirProgressTest {
    @Test
    void reportsCompletedFilesWithoutChangingTheDirectoryDiff(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("one"), "first");
        Path nested = Files.createDirectory(root.resolve("nested"));
        Files.writeString(nested.resolve("two"), "second");
        Files.createDirectory(root.resolve("empty"));
        List<Long> progress = new ArrayList<>();

        HashedDir withProgress = new HashedDir(root, null, false, true, progress::add);
        HashedDir.Diff diff = withProgress.diff(new HashedDir(root, null, false, true), null);

        assertEquals(List.of(1L, 2L), progress);
        assertTrue(diff.extra.isEmpty());
        assertTrue(diff.mismatch.isEmpty());
    }
}
