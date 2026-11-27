package dev.workeverywhere;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class SessionTransferTest {
    @Test public void aPackageCannotWriteOutsideItsNewWorkspace() throws Exception {
        Path scratch=Files.createTempDirectory("transfer-boundary");
        Path existing=scratch.resolve("keep.txt");
        Files.write(existing,new byte[]{9});
        Path abandoned=Files.createDirectories(scratch.resolve("work-everywhere-transfer-v1/txn-12345"));
        Files.write(abandoned.resolve("partial.bundle"),new byte[]{1,2});
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("untracked/../../keep.txt"));
            zip.write(new byte[]{0}); zip.closeEntry();
        }
        SessionTransfer importer=new SessionTransfer(scratch.toFile(),"git",null);
        try {
            importer.restore(new ByteArrayInputStream(bytes.toByteArray()),AgentSection.CODEX);
            fail("path traversal");
        } catch(IOException expected) { assertTrue(expected.getMessage().contains("Path")); }
        assertArrayEquals(new byte[]{9},Files.readAllBytes(existing));
        assertFalse(Files.exists(abandoned));
    }
    @Test public void exportedConversationResumesWithItsBranchIndexAndLocalFiles() throws Exception {
        for (String agent:Arrays.asList("codex","claude")) {
            Path scratch=Files.createTempDirectory("transfer-"+agent);
            Path repo=Files.createDirectory(scratch.resolve("work"));
            GitWorktree git=new GitWorktree(repo.toFile(),"git",null);
            git.command("init","-b","feature/test","--object-format="+(agent.equals("claude") ? "sha256" : "sha1"));
            git.command("config","user.name","Test"); git.command("config","user.email","test@example.invalid");
            Path tracked=repo.resolve("partial.txt");
            Files.write(tracked,"base\n".getBytes(StandardCharsets.UTF_8)); git.command("add",".");
            git.command("commit","-m","Local commit");
            Files.write(tracked,"staged\n".getBytes(StandardCharsets.UTF_8)); git.command("add",".");
            Files.write(tracked,"working\n".getBytes(StandardCharsets.UTF_8));
            byte[] untracked={0,10,13,42};
            Files.write(repo.resolve("notes.bin"),untracked);
            Files.write(repo.resolve("intent.txt"),"draft\n".getBytes(StandardCharsets.UTF_8));
            git.command("add","-N","intent.txt");
            String id=UUID.randomUUID().toString();
            Path profile=scratch.resolve("desktop-profile");
            Path transcript=agent.equals("codex") ? profile.resolve("sessions/2026/11/27/rollout-2026-11-27T10-00-00-"+id+".jsonl") :
                profile.resolve("projects/test/"+id+".jsonl");
            Files.createDirectories(transcript.getParent());
            JSONObject msg=new JSONObject().put("cwd",repo.toString()).put("id",id).put("sessionId",id);
            JSONObject row=agent.equals("codex") ? new JSONObject().put("type","session_meta").put("payload",msg) : msg;
            row.put("timestamp","2026-11-27T10:00:00Z");
            Files.write(transcript,(row+"\n"+new JSONObject().put("message","marker-927")+"\n").getBytes(StandardCharsets.UTF_8));
            Files.write(profile.resolve("auth.json"),"must stay local".getBytes(StandardCharsets.UTF_8));
            Path archive=scratch.resolve("out.zip");
            File exporter=new File("../tools/export_session.py");
            if(!exporter.isFile()) exporter=new File("tools/export_session.py");
            ProcessBuilder pb=new ProcessBuilder(System.getProperty("os.name").startsWith("Windows")?"python":"python3",exporter.getCanonicalPath(),
                agent,"--repo",repo.toString(),"--session",id,"--out",archive.toString()).redirectErrorStream(true);
            pb.environment().put(agent.equals("codex")?"CODEX_HOME":"CLAUDE_CONFIG_DIR",profile.toString());
            Process process=pb.start();
            String output=new Scanner(process.getInputStream(),"UTF-8").useDelimiter("\\A").next();
            assertEquals(output,0,process.waitFor());
            File phone=scratch.resolve("phone").toFile();
            AgentSection owner=agent.equals("codex")?AgentSection.CODEX:AgentSection.CLAUDE;
            SessionTransfer importer=new SessionTransfer(phone,"git",null);
            SessionTransfer.Imported result;
            try(InputStream in=Files.newInputStream(archive)) { result=importer.restore(in,owner); }
            GitWorktree restored=new GitWorktree(result.folder,"git",null);
            assertEquals("feature/test",restored.branch());
            for(String[] args:new String[][]{{"rev-parse","HEAD"},{"diff","--cached"},{"diff"},{"status","--porcelain","-z"}})
                assertEquals(git.command(args).output,restored.command(args).output);
            assertArrayEquals(untracked,Files.readAllBytes(new File(result.folder,"notes.bin").toPath()));
            String restoredLog=new String(Files.readAllBytes(result.transcript.toPath()),StandardCharsets.UTF_8);
            assertTrue(restoredLog.contains("marker-927"));
            assertTrue(restoredLog.contains(result.folder.getCanonicalPath().replace("\\","\\\\")) || restoredLog.contains(result.folder.getCanonicalPath().replace("\\","/")));
            assertFalse(new File(phone,owner.folder+"/auth.json").exists());
            Files.write(new File(result.folder,"new-on-phone").toPath(),new byte[]{3});
            try(InputStream in=Files.newInputStream(archive)) {
                assertEquals(result.folder,importer.restore(in,owner).folder);
            }
            assertTrue(new File(result.folder,"new-on-phone").exists());
        }
    }
}
