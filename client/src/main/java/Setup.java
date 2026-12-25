import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Setup {
    static final Path HOME=Kloot.HOME;
    static String adb(String device, String input, String... command) throws Exception {
        List<String> args=new ArrayList<>(List.of("adb","-s",device));
        args.addAll(List.of(command));
        var pb=new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD);
        if (input!=null) pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        var p=pb.start();
        try {
            try(var stream=p.getOutputStream()) { if(input!=null) stream.write(input.getBytes(UTF_8)); }
            if(!p.waitFor(20,TimeUnit.SECONDS) || p.exitValue()!=0)
                throw new IOException("ADB enrollment failed. Check device, app and debugging.");
            return input==null ? new String(p.getInputStream().readAllBytes(),UTF_8).trim() : "";
        } finally { if(p.isAlive()) p.destroyForcibly(); }
    }
    static void pair(String[] args) throws Exception {
        if(args.length!=4 || !args[2].matches("[A-Za-z0-9._-]{1,32}") ||
            !args[3].matches("[a-z][a-z0-9-]{4,28}[a-z0-9]"))
            throw new IllegalArgumentException("--pair DEVICE COMPUTER_NAME PROJECT_ID");
        String device=args[1], name=args[2], project=args[3];
        Files.createDirectories(HOME);
        Path file=HOME.resolve("client.properties");
        String uid=adb(device,null,"exec-out","run-as","dev.bavon.orbit","cat","files/cloud-uid.txt");
        if(!uid.matches("[a-zA-Z0-9_-]{10,128}")) throw new IOException("Open Kloot once to sign in");
        Properties config=new Properties();
        if(Files.exists(file)) {
            try(var in=Files.newInputStream(file)){config.load(in);}
            if(!uid.equals(config.getProperty("uid")) || !project.equals(config.getProperty("project_id"))
                || !name.equals(config.getProperty("name"))) throw new IOException("Already paired with another watch or name");
        } else {
            var bytes=new byte[32]; new SecureRandom().nextBytes(bytes);
            config.setProperty("key",Base64.getEncoder().encodeToString(bytes));
            config.setProperty("client",UUID.randomUUID().toString().replace("-",""));
            config.setProperty("uid",uid); config.setProperty("project_id",project); config.setProperty("name",name);
            var tmp=Files.createTempFile(HOME,"pair-",".tmp");
            try(var out=Files.newOutputStream(tmp)){config.store(out,"Private Kloot enrollment");}
            Files.move(tmp,file);
        }
        String client=config.getProperty("client");
        if(!client.matches("[a-f0-9]{32}")) throw new IOException("Invalid ID");
        String data=name+"\n"+config.getProperty("key");
        // Only stdin carries the new key. Never send credentials in process arguments.
        adb(device,data,"shell","-T","run-as","dev.bavon.orbit","tee","files/client-"+client);
        if(!data.equals(adb(device,null,"exec-out","run-as","dev.bavon.orbit","cat","files/client-"+client)))
            throw new IOException("Watch registration mismatch");
        adb(device,null,"shell","am","start","-W","-n","dev.bavon.orbit/.MainActivity","-f","0x10008000");
        System.out.println("Paired "+name+". Wait for Cloud ready.");
    }
    static String quote(Path path) {
        var value=path.toAbsolutePath().toString();
        if(Kloot.WINDOWS) value=value.replace('\\','/');
        return "'"+value.replace("'","'\\''")+"'";
    }
    static String launcher(){
        return quote(HOME.resolve("service").resolve(Kloot.WINDOWS?"kloot-hook.exe":"kloot-hook"));
    }
    static void switchHooks(boolean useService) throws Exception {
        switchHooks(useService,false);
    }
    static String ipc(){
        return quote(Path.of(System.getProperty("java.home"),"bin",Kloot.WINDOWS?"java.exe":"java"))
            +" -jar "+quote(HOME.resolve("service/kloot.jar"))+" --ipc";
    }
    static boolean background(JsonObject hooks,String command){
        String before=hooks.toString();
        for(String event:List.of("PreToolUse","PermissionRequest","PostToolUse","PostToolUseFailure","UserPromptSubmit")){
            var keep=new JsonArray();
            if(hooks.has(event)) for(var group:hooks.getAsJsonArray(event)){
                var match=group.getAsJsonObject();
                if(!match.has("hooks")){ keep.add(group); continue; }
                var others=new JsonArray();
                for(var entry:match.getAsJsonArray("hooks")){
                    String cmd=Hook.str(entry.getAsJsonObject(),"command");
                    boolean probe=("^"+WrapUp.TOOL+"$").equals(Hook.str(match,"matcher"))
                        && cmd.equals("bash "+quote(HOME.resolve("wrap-up-probe.sh"))+" "+event);
                    if(!probe && !cmd.equals(launcher()+" --wrap") && !cmd.equals(ipc()+"-wrap")) others.add(entry);
                }
                if(!others.isEmpty()){match.add("hooks",others);keep.add(match);}
            }
            boolean wake=event.equals("PostToolUse");
            if(command!=null && (wake || event.equals("UserPromptSubmit"))){
                var match=new JsonObject();
                if(wake) match.addProperty("matcher","^"+WrapUp.TOOL+"$");
                var action=new JsonObject();
                action.addProperty("type","command");
                action.addProperty("command",command);
                action.addProperty(wake?"asyncRewake":"async",true);
                action.addProperty("timeout",wake?Timeouts.HOOK_LIMIT.toSeconds():10);
                var list=new JsonArray();list.add(action);match.add("hooks",list);keep.add(match);
            }
            if(keep.isEmpty()) hooks.remove(event); else hooks.add(event,keep);
        }
        return !before.equals(hooks.toString());
    }
    static void switchHooks(boolean useService,boolean javaClient) throws Exception {
        Timeouts.initialize();
        Path settings=Path.of(System.getProperty("user.home"),".claude","settings.json");
        String original=Files.readString(settings);
        var root=JsonParser.parseString(original).getAsJsonObject();
        var hooks=root.getAsJsonObject("hooks");
        Path java=Path.of(System.getProperty("java.home"),"bin",Kloot.WINDOWS?"java.exe":"java");
        String jar=" -jar "+quote(HOME.resolve("app/kloot.jar"))+" --hook";
        String replacement=useService?(javaClient?ipc():launcher()):quote(java)+jar;
        int changes=0;
        for(String event:List.of("PermissionRequest","PostToolUse","PostToolUseFailure")){
            int found=0;
            for(var group:hooks.getAsJsonArray(event)) {
                var match=group.getAsJsonObject();
                if(!"^(AskUserQuestion|Bash|PowerShell)$".equals(Hook.str(match,"matcher"))) continue;
                for(var entry:match.getAsJsonArray("hooks")){
                    var hook=entry.getAsJsonObject();
                    String cmd=Hook.str(hook,"command");
                    if(!cmd.endsWith(jar) && !cmd.equals(launcher()) && !cmd.equals(ipc())) continue;
                    found++;
                    if(event.equals("PermissionRequest") && !new JsonPrimitive(Timeouts.HOOK_LIMIT.toSeconds()).equals(hook.get("timeout"))){
                        hook.addProperty("timeout",Timeouts.HOOK_LIMIT.toSeconds());
                        changes++;
                    }
                    if(!cmd.equals(replacement)){hook.addProperty("command",replacement); changes++;}
                }
            }
            if(found!=1) throw new IOException("Expected one Kloot hook for "+event);
        }
        if(background(hooks,useService?(javaClient?ipc()+"-wrap":launcher()+" --wrap"):null)) changes++;
        if(changes!=0) saveSettings(settings,original,root);
        System.out.println("Kloot hooks: "+(useService?"service":"standalone"));
    }
    static void install() throws Exception {
        Timeouts.initialize();
        Path java=Path.of(System.getProperty("java.home"),"bin",Kloot.WINDOWS?"java.exe":"java");
        Path jar=Path.of(Kloot.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if(!Files.isRegularFile(jar)) throw new IOException("Install from the distribution jar");
        String command=quote(java)+" -jar "+quote(jar)+" --hook";
        Path settings=Path.of(System.getProperty("user.home"),".claude","settings.json");
        Files.createDirectories(settings.getParent());
        String original=Files.exists(settings)?Files.readString(settings):"{}";
        var root=JsonParser.parseString(original).getAsJsonObject();
        if(!root.has("hooks")) root.add("hooks",new JsonObject());
        var hooks=root.getAsJsonObject("hooks");
        background(hooks,null);
        for(String event:List.of("PreToolUse","PermissionRequest","PostToolUse","PostToolUseFailure")) {
            var keep=new JsonArray();
            if(hooks.has(event)) for(var group:hooks.getAsJsonArray(event)) {
                var match=group.getAsJsonObject();
                if(!match.has("hooks")) { keep.add(group); continue; }
                var others=new JsonArray();
                for(var entry:match.getAsJsonArray("hooks")) {
                    String cmd=Hook.str(entry.getAsJsonObject(),"command");
                    boolean old=Kloot.WINDOWS && (cmd.endsWith("-File \""+HOME.resolve("ClaudeCommand.ps1")+"\"") ||
                        cmd.endsWith("-File \""+HOME.resolve("ClaudeQuestion.ps1")+"\""));
                    if(!old && !cmd.equals(ipc()) && !cmd.equals(launcher()) && !cmd.equals(command) && !cmd.endsWith(" -jar "+quote(jar)+" --hook")) others.add(entry);
                }
                if(!others.isEmpty()){ match.add("hooks",others); keep.add(match); }
            }
            if(!event.equals("PreToolUse")) {
                var group=new JsonObject(); group.addProperty("matcher","^(AskUserQuestion|Bash|PowerShell)$");
                var action=new JsonObject(); action.addProperty("type","command");
                action.addProperty("command",command);
                action.addProperty("timeout",event.equals("PermissionRequest")?Timeouts.HOOK_LIMIT.toSeconds():Duration.ofMinutes(1).toSeconds());
                if(!event.equals("PermissionRequest")) action.addProperty("async",true);
                var list=new JsonArray(); list.add(action); group.add("hooks",list); keep.add(group);
            }
            if(keep.isEmpty()) hooks.remove(event); else hooks.add(event,keep);
        }
        saveSettings(settings,original,root);
        System.out.println("Installed Java hooks. Start a fresh Claude session.");
    }
    private static void saveSettings(Path settings,String original,JsonObject root) throws IOException {
        var tmp=Files.createTempFile(settings.getParent(),"kloot-",".tmp");
        Files.writeString(tmp,new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root));
        if(Files.exists(settings)) {
            if(!Files.readString(settings).equals(original)) throw new IOException("Settings changed during installation");
            Files.copy(settings,HOME.resolve("settings-before-java-"+System.currentTimeMillis()+".json"));
        }
        Files.move(tmp,settings,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
}
