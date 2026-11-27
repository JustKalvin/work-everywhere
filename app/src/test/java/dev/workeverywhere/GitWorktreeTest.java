package dev.workeverywhere;

import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class GitWorktreeTest {
    @Test public void inspectPartiallyStagedFileInTheSelectedWorktree() throws Exception {
        File repo = Files.createTempDirectory("work-git-inspect").toFile();
        GitWorktree git = new GitWorktree(repo, "git", null);
        git.command("init", "-b", "main");
        File file = new File(repo,"with spaces.txt");
        Files.write(file.toPath(),"base\n".getBytes(StandardCharsets.UTF_8));
        git.command("add", ".");
        git.command("-c","user.name=Test","-c","user.email=test@example.invalid","commit","-m","base");
        Files.write(file.toPath(),"staged\n".getBytes(StandardCharsets.UTF_8));
        git.command("add", ".");
        Files.write(file.toPath(),"working\n".getBytes(StandardCharsets.UTF_8));
        List<GitWorktree.Change> changes = git.changes();
        assertEquals(2, changes.size());
        assertEquals(GitWorktree.Group.STAGED,changes.get(0).group);
        assertEquals(GitWorktree.Group.UNSTAGED,changes.get(1).group);
        assertTrue(git.diff(changes.get(0)).contains("+staged"));
        assertTrue(git.diff(changes.get(1)).contains("+working"));
        assertEquals("MM with spaces.txt\0",git.command("status","--porcelain=v1","-z").output);
    }

    @Test public void historyTracksTheSelectedBranchAndLocalUpstreamSnapshot() throws Exception {
        File repo=Files.createTempDirectory("work-history").toFile();
        GitWorktree git=new GitWorktree(repo,"git",null);
        git.command("init","-b","main");
        assertTrue(git.history(0).isEmpty());
        git.command("config","user.name","Test");
        git.command("config","user.email","test@example.invalid");
        Files.write(new File(repo,"first.bin").toPath(),new byte[]{0,1,2});
        git.command("add",".");
        git.command("commit","-m","First");
        String first=git.command("rev-parse","HEAD").output.trim();
        assertEquals("No upstream configured",git.upstream());
        git.command("remote","add","origin","https://github.com/example/private.git");
        git.command("config","branch.main.remote","origin");
        git.command("config","branch.main.merge","refs/heads/main");
        assertTrue(git.upstream().startsWith("Upstream unavailable"));
        git.command("update-ref","refs/remotes/origin/main",first);
        git.command("mv","first.bin","new.bin");
        git.command("commit","-m","Rename");
        List<GitWorktree.Commit> history=git.history(0);
        assertEquals(2,history.size());
        assertEquals("Local · not on origin/main",history.get(0).status);
        assertEquals("On origin/main",history.get(1).status);
        GitWorktree.Change rename=git.files(history.get(0).id).get(0);
        assertEquals("first.bin",rename.from);
        assertEquals("new.bin",rename.path);
        assertTrue(git.commitDiff(first,git.files(first).get(0)).contains("Binary"));
        File other=new File(repo.getParentFile(),repo.getName()+"-w");
        git.command("worktree","add","-b","alternate",other.toString(),first);
        assertEquals(1,new GitWorktree(other,"git",null).history(0).size());
    }
}
