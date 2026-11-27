package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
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
            String scenario=args.getString("scenario","");
            if (scenario.equals("wifi")) {
                scratch=Files.createTempDirectory(ctx.getCacheDir().toPath(),"wifi-proof-").toFile();
                WifiAcceptance.run(ctx,scratch,args.getString("png"));
                report.putString("wifi","Verified QR, certificate pin, pairing, ZIP in both directions and return receipt.");
                status=Activity.RESULT_OK;
                return;
            }
            if (scenario.equals("phone-skills")) {
                RuntimeFiles runtime = new RuntimeFiles(ctx);
                for (AgentSection agent : AgentSection.values()) verifyPhoneSkill(runtime, agent);
                status = Activity.RESULT_OK;
                return;
            }
            if(!scenario.equals("runtime") && !scenario.equals("locked")) {
                progress("layout");
                ActivityMonitor monitor=addMonitor(ConsoleActivity.class.getName(),null,false);
                launch("");
                ConsoleActivity ui=(ConsoleActivity)monitor.waitForActivityWithTimeout(20000);
                removeMonitor(monitor);
                require(ui!=null,"launcher did not open");
                try {
                    runOnMainSync(() -> ui.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON));
                    for(int i=0;i<1800 && (ui.service==null || !ui.service.ready);i++) SystemClock.sleep(100);
                    require(ui.service!=null && ui.service.ready,"runtime");
                    if(scenario.equals("tablet")) {
                        tablet(ui,1600,2560); tablet(ui,2560,1600);
                    } else exerciseLayout(ui,"");
                } finally { runOnMainSync(ui::finish); }
            }
            if(!scenario.equals("layout") && !scenario.equals("tablet")) {
                RuntimeFiles runtime=new RuntimeFiles(ctx);
                runtime.install(); runtime.installClaude(); runtime.updateClaudeDns();
                scratch=Files.createTempDirectory(ctx.getCacheDir().toPath(),"we-accept-").toFile();
                progress("account status");
                runtimeStatus(runtime,scratch);
                if(scenario.equals("locked") && !isLocked(ctx)) {
                    require(getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN),"screen lock unavailable");
                    for(int i=0;i<100 && !isLocked(ctx);i++) SystemClock.sleep(100);
                    require(isLocked(ctx),"screen did not lock");
                }
                boolean complete=true;
                for(AgentSection agent:AgentSection.values()) {
                    progress("resume "+agent.title);
                    boolean locked=isLocked(ctx);
                    try {
                        exerciseTransfer(runtime,scratch,agent);
                        boolean stayedLocked=locked && isLocked(ctx);
                        report.putString(agent.mode+"-screen-locked",String.valueOf(stayedLocked));
                        if(scenario.equals("locked")) require(stayedLocked,"screen unlocked during scenario");
                    } catch(Exception e) {
                        report.putString(agent.mode+"-failure",e.getClass().getSimpleName()+": "+e.getMessage()); complete=false;
                    }
                }
                require(complete,"resume scenario");
            }
            status=Activity.RESULT_OK;
        } catch(Throwable e) {
            report.putString("failure",e.getClass().getSimpleName()+": "+e.getMessage());
        } finally {
            if(scratch!=null) try { clean(scratch); } catch(IOException e) { report.putString("cleanup",e.getMessage()); status=Activity.RESULT_CANCELED; }
            finish(status,report);
        }
    }
    private void progress(String text) { Bundle status=new Bundle(); status.putString("stage",text); sendStatus(1,status); }
    private void launch(String flags) throws IOException {
        try(InputStream input=new android.os.ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand(
                "am start "+flags+" -n com.termux/dev.workeverywhere.ConsoleActivity"))) {
            byte[] block=new byte[512]; while(input.read(block)!=-1) { }
        }
    }
    private boolean isLocked(Context ctx) {
        return !ctx.getSystemService(android.os.PowerManager.class).isInteractive() && ctx.getSystemService(KeyguardManager.class).isDeviceLocked();
    }
    private static void require(boolean ok,String stage) throws IOException { if(!ok) throw new IOException(stage); }
    private void tablet(ConsoleActivity host,int width,int height) throws Exception {
        String name="tablet-"+width+"x"+height;
        try(ImageReader surface=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2)) {
            surface.setOnImageAvailableListener(reader -> {
                try(Image frame=reader.acquireLatestImage()) { }
            },new android.os.Handler(android.os.Looper.getMainLooper()));
            VirtualDisplay display=host.getSystemService(DisplayManager.class).createVirtualDisplay(name,width,height,320,
                surface.getSurface(),DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);
            require(display!=null,"virtual display");
            try {
                ActivityMonitor monitor=addMonitor(ConsoleActivity.class.getName(),null,false);
                int id=display.getDisplay().getDisplayId();
                launch("--display "+id+" -f 0x18000000");
                ConsoleActivity ui=(ConsoleActivity)monitor.waitForActivityWithTimeout(15000);
                removeMonitor(monitor); require(ui!=null,"tablet activity");
                try {
                    require(ui.getWindowManager().getDefaultDisplay().getDisplayId()==id,"tablet display routing");
                    for(int i=0;i<200 && ui.service==null;i++) SystemClock.sleep(100);
                    require(ui.service!=null,"tablet service");
                    exerciseLayout(ui,name+"-");
                } finally { runOnMainSync(ui::finish); }
            } finally { display.release(); }
        }
    }
    private void exerciseLayout(ConsoleActivity ui,String prefix) throws Exception {
        Configuration config=ui.getResources().getConfiguration();
        report.putString(prefix+"viewport",config.screenWidthDp+"x"+config.screenHeightDp+"dp");
        for(AgentSection agent:AgentSection.values()) {
            runOnMainSync(() -> ui.mainMenu.agents.getChildAt(agent.ordinal()).performClick());
            waitForIdleSync();
            for(int i=0;i<100 && !ui.importSession.isShown();i++) SystemClock.sleep(50);
            require(ui.importSession.isShown() && ui.importSession.isEnabled(),"import button "+agent.title
                +" visible="+ui.importSession.isShown()+" enabled="+ui.importSession.isEnabled()+" resumed="+ui.resumed);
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
                report.putString(prefix+"layout-"+agent.mode,ui.terminal.getWidth()+"x"+ui.terminal.getHeight()+"px · PTY + IME");
            } finally {
                runOnMainSync(() -> { ui.onBackPressed(); ui.onBackPressed(); ui.service.removeSession(id[0]); });
            }
        }
        typeIntoPty(ui);
        report.putString(prefix+"keyboard","text received by Bash through Android InputConnection");
    }
    private void typeIntoPty(ConsoleActivity ui) throws Exception {
        File output=File.createTempFile("we-keyboard-",".txt",ui.getCacheDir());
        int id=-42;
        SessionService svc=ui.service;
        require(!svc.sessions.containsKey(id),"test session in use");
        String bash=svc.runtime.prefix+"/bin/bash";
        TerminalSessionClient callbacks=(TerminalSessionClient)java.lang.reflect.Proxy.newProxyInstance(
            TerminalSessionClient.class.getClassLoader(),new Class<?>[]{TerminalSessionClient.class},(proxy,method,args) -> null);
        try {
            runOnMainSync(() -> {
                TerminalSession shell=new TerminalSession(bash,ui.getCacheDir().getPath(),
                    new String[]{"bash","-c","IFS= read -r line && printf %s \"$line\" > \"$1\"","keyboard",output.getPath()},
                    svc.runtime.environment(),80,callbacks);
                svc.sessions.put(id,shell); svc.folders.put(id,ui.getCacheDir());
                svc.modes.put(id,"diagnostics"); svc.owners.put(id,AgentSection.CODEX);
                shell.updateSize(80,24,8,16);
                ui.onNewIntent(new Intent().putExtra(SessionService.SESSION,id));
                ui.terminal.onCreateInputConnection(new EditorInfo()).commitText("keyboard-/$\n",1);
            });
            for(int i=0;i<100 && output.length()==0;i++) SystemClock.sleep(50);
            require(new String(Files.readAllBytes(output.toPath()),StandardCharsets.UTF_8).equals("keyboard-/$"),"IME text did not reach PTY");
        } finally {
            runOnMainSync(() -> { ui.onBackPressed(); ui.onBackPressed(); svc.removeSession(id); });
            Files.deleteIfExists(output.toPath());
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

    private void verifyPhoneSkill(RuntimeFiles runtime, AgentSection agent) throws Exception {
        String name = "move-session-to-laptop";
        File skill = new File(runtime.home, agent.folder + "/skills/" + name);
        require(new File(skill, "SKILL.md").isFile() && new File(skill, "scripts/export-phone.sh").isFile(), agent.title + " skill files");
        String bin = runtime.prefix + "/bin/";
        boolean codex = agent == AgentSection.CODEX;
        ProcessBuilder builder = codex ? runtime.appServer(runtime.projects) : cli(runtime, runtime.projects, bin + "bash", bin + "claude",
            "--print", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose", "--no-session-persistence");
        Process child = builder.redirectError(new File("/dev/null")).start();
        java.util.concurrent.ExecutorService reader = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            boolean listed = reader.submit(() -> {
                try (BufferedReader lines = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
                     PrintWriter writer = new PrintWriter(child.getOutputStream(), true)) {
                    writer.println(codex ? "{\"id\":1,\"method\":\"initialize\",\"params\":{\"clientInfo\":{\"name\":\"phone-skill-check\",\"version\":\"1\"}}}"
                        : "{\"type\":\"control_request\",\"request_id\":\"check\",\"request\":{\"subtype\":\"initialize\"}}");
                    for (String line; (line = lines.readLine()) != null;) {
                        JSONObject msg = new JSONObject(line);
                        if (codex && msg.optInt("id") == 1) {
                            writer.println("{\"method\":\"initialized\",\"params\":{}}");
                            writer.println("{\"id\":2,\"method\":\"skills/list\",\"params\":{}}");
                        } else if (codex && msg.optInt("id") == 2) {
                            JSONArray groups = msg.getJSONObject("result").getJSONArray("data");
                            for (int i = 0; i < groups.length(); i++) {
                                JSONArray skills = groups.getJSONObject(i).getJSONArray("skills");
                                for (int j = 0; j < skills.length(); j++) if (name.equals(skills.getJSONObject(j).optString("name"))) return true;
                            }
                            return false;
                        } else if (!codex && "control_response".equals(msg.optString("type"))) {
                            JSONArray commands = msg.getJSONObject("response").getJSONObject("response").getJSONArray("commands");
                            for (int i = 0; i < commands.length(); i++) if (name.equals(commands.getJSONObject(i).optString("name"))) return true;
                            return false;
                        }
                    }
                    return false;
                }
            }).get(60, TimeUnit.SECONDS);
            require(listed, agent.title + " did not list the phone skill");
            report.putString(agent.mode + "-skill", name + " discovered by the native CLI");
        } finally {
            child.destroyForcibly();
            reader.shutdownNow();
        }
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
