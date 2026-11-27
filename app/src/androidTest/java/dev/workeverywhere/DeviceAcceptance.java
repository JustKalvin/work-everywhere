package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import com.termux.terminal.TerminalSession;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Signed, separately installed instrumentation. Its synthetic histories live under a fresh cache directory. */
public class DeviceAcceptance extends Instrumentation {
    private Bundle args;
    private final Bundle report=new Bundle();
    @Override public void onCreate(Bundle args) { this.args=args; start(); }
    @Override public void onStart() {
        int status=Activity.RESULT_CANCELED;
        File scratch=null;
        try {
            Context ctx=getTargetContext();
            Configuration cfg=ctx.getResources().getConfiguration();
            report.putString("device",Build.MODEL+" · Android "+Build.VERSION.RELEASE+" · "+Build.SUPPORTED_ABIS[0]);
            report.putString("viewport",cfg.screenWidthDp+"x"+cfg.screenHeightDp+"dp");
            ConsoleActivity ui=(ConsoleActivity)startActivitySync(new Intent(ctx,ConsoleActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try {
                for(int i=0;i<1800 && (ui.service==null || !ui.service.ready);i++) SystemClock.sleep(100);
                require(ui.service!=null && ui.service.ready,"runtime");
                exerciseLayout(ui);
                if(!"layout".equals(args.getString("scenario"))) {
                    RuntimeFiles runtime=ui.service.runtime;
                    scratch=Files.createTempDirectory(ctx.getCacheDir().toPath(),"we-accept-").toFile();
                    runtimeStatus(runtime,scratch);
                    for(AgentSection agent:AgentSection.values()) exerciseTransfer(runtime,scratch,agent);
                }
            } finally { runOnMainSync(ui::finish); }
            status=Activity.RESULT_OK;
        } catch(Throwable e) {
            report.putString("failure",e.getClass().getSimpleName()+": "+e.getMessage());
        } finally {
            if(scratch!=null) try { clean(scratch); } catch(IOException e) { report.putString("cleanup",e.getMessage()); status=Activity.RESULT_CANCELED; }
            finish(status,report);
        }
    }
    private static void require(boolean ok,String stage) throws IOException { if(!ok) throw new IOException(stage); }
    private void exerciseLayout(ConsoleActivity ui) throws Exception {
        for(AgentSection agent:AgentSection.values()) {
            runOnMainSync(() -> ((Button)ui.picker.getChildAt(agent.ordinal())).performClick());
            waitForIdleSync();
            require(ui.importSession.isShown() && ui.importSession.isEnabled(),"import button");
            final int[] id={0};
            runOnMainSync(() -> id[0]=ui.service.open("diagnostics",ui.service.runtime.projects,"",agent));
            try {
                runOnMainSync(() -> ui.onNewIntent(new Intent().putExtra(SessionService.SESSION,id[0])));
                waitForIdleSync();
                require(ui.terminal.isShown() && ui.terminal.getWidth()>0 && ui.terminal.getHeight()>0,"terminal dimensions");
                final boolean[] input={false};
                runOnMainSync(() -> input[0]=ui.terminal.requestFocus() && ui.terminal.onCreateInputConnection(new EditorInfo())!=null);
                require(input[0],"input connection");
                TerminalSession shell=ui.service.sessions.get(id[0]);
                for(int i=0;i<1800 && shell.isRunning();i++) SystemClock.sleep(100);
                require(shell.getExitStatus()==0,"native diagnostics "+agent.title);
                report.putString("layout-"+agent.mode,ui.terminal.getWidth()+"x"+ui.terminal.getHeight()+"px · PTY + IME");
            } finally {
                runOnMainSync(() -> { ui.onBackPressed(); ui.onBackPressed(); ui.service.removeSession(id[0]); });
            }
        }
    }
    private static ProcessBuilder cli(RuntimeFiles r,File cwd,String... argv) {
        ProcessBuilder p=new ProcessBuilder(argv).directory(cwd);
        p.environment().clear();
        for(String kv:r.environment()) {
            int i=kv.indexOf('=');
            p.environment().put(kv.substring(0,i),kv.substring(i+1));
        }
        return p;
    }
    private static int execute(ProcessBuilder pb,File log,int seconds) throws Exception {
        Process child=pb.redirectErrorStream(true).redirectOutput(log).start();
        try {
            if(child.waitFor(seconds,TimeUnit.SECONDS)) return child.exitValue();
            throw new IOException("Timed out running "+new File(pb.command().get(0)).getName());
        } finally { child.destroyForcibly(); }
    }
    private void runtimeStatus(RuntimeFiles r,File scratch) throws Exception {
        File log=new File(scratch,"auth-status");
        String bin=r.prefix+"/bin/";
        int codex=execute(cli(r,scratch,bin+"codex","login","status"),log,30);
        report.putString("codex-login",codex==0 ? "logged in" : "not confirmed");
        int claude=execute(cli(r,scratch,bin+"bash",bin+"claude","auth","status"),log,180);
        report.putString("claude-login",claude==0 ? "logged in" : "not confirmed");
    }
    private void exerciseTransfer(RuntimeFiles r,File scratch,AgentSection agent) throws Exception {
        String key=agent==AgentSection.CODEX ? "codex" : "claude";
        File isolated=new File(scratch,key);
        SessionTransfer importer=new SessionTransfer(isolated,r.prefix+"/bin/git",r.environment());
        SessionTransfer.Imported session;
        try(InputStream input=getContext().getAssets().open(key+".zip")) { session=importer.restore(input,agent); }
        GitWorktree git=GitWorktree.android(r,session.folder);
        require(git.branch().equals("device-transfer") && git.history(0).get(0).title.equals("local laptop commit"),key+" branch/head");
        require(git.command("diff","--cached").output.contains("+staged") && git.command("diff").output.contains("+working"),key+" split diff");
        require(Arrays.equals(Files.readAllBytes(new File(session.folder,"untracked.bin").toPath()),new byte[]{0,5,10,15}),key+" untracked");
        report.putString(key+"-transfer","commit, branch, index, worktree, untracked bytes");
        String bin=r.prefix+"/bin/";
        try(ModelFixture fixture=new ModelFixture()) {
            String endpoint="http://127.0.0.1:"+fixture.port();
            ProcessBuilder p;
            if(agent==AgentSection.CODEX) {
                p=cli(r,session.folder,bin+"codex","--no-daemon","exec","-c","model_provider=\"fixture\"","-c",
                    "model_providers.fixture.name=\"Fixture\"","-c","model_providers.fixture.base_url=\""+endpoint+"/v1\"","-c",
                    "model_providers.fixture.wire_api=\"responses\"","-c","model_providers.fixture.supports_websockets=false",
                    "-c","model=\"gpt-5\"","resume",session.id,"What was the code word?");
                p.environment().put("CODEX_HOME",new File(isolated,".codex").toString());
            } else {
                p=cli(r,session.folder,bin+"bash",bin+"claude","--resume",session.id,"--print","--model","claude-sonnet-4-6",
                    "--max-turns","1","--","What was the code word?");
                p.environment().put("CLAUDE_CONFIG_DIR",new File(isolated,".claude").toString());
                p.environment().put("ANTHROPIC_BASE_URL",endpoint); p.environment().put("ANTHROPIC_API_KEY","fixture");
                p.environment().put("CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC","1");
            }
            p.environment().put("HOME",isolated.getPath());
            File log=new File(scratch,key+"-resume.log");
            int code=execute(p,log,100);
            // Only the isolated synthetic session ran here. Never include the login-status output.
            if(!fixture.sawHistory || code!=0) {
                String msg=new String(Files.readAllBytes(log.toPath()),StandardCharsets.UTF_8);
                throw new IOException(key+" resume "+code+", history="+fixture.sawHistory+", "+msg.substring(Math.max(0,msg.length()-1000)));
            }
            report.putString(key+"-resume","native CLI sent imported context to on-device model fixture");
        }
    }
    private static void clean(File root) throws IOException {
        Files.walkFileTree(root.toPath(),new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path p,BasicFileAttributes a) throws IOException { Files.delete(p); return FileVisitResult.CONTINUE; }
            @Override public FileVisitResult postVisitDirectory(Path p,IOException e) throws IOException { if(e!=null) throw e; Files.delete(p); return FileVisitResult.CONTINUE; }
        });
    }
}
