import dev.bavon.orbit.CloudEnvelope;
import java.security.*;
import java.util.*;
import java.nio.file.Files;

class CloudTest {
    public static void main(String[] args) throws Exception {
        var config=Files.createTempFile("kloot-window-", ".properties");
        try {
            if(Timeouts.read(config,false).toSeconds()!=900 || Timeouts.read(config,true).toSeconds()!=300) throw new AssertionError();
            Files.writeString(config,"questionMinutes=30\ncommandMinutes=1\n");
            if(Timeouts.read(config,false).toSeconds()!=1800 || Timeouts.read(config,true).toSeconds()!=60) throw new AssertionError();
            for(String invalid:List.of("0","31","-1","abc")){
                Files.writeString(config,"commandMinutes="+invalid);
                try { Timeouts.read(config,true); throw new AssertionError(); }
                catch(java.io.IOException expected) { }
            }
        } finally { Files.deleteIfExists(config); }
        var key = new byte[32];
        new SecureRandom().nextBytes(key);
        var cipher = new CloudEnvelope(Base64.getEncoder().encodeToString(key));
        var q = cipher.seal("question","Where? 🌍");
        if (!cipher.open("question",q).equals("Where? 🌍")) throw new AssertionError();
        try { cipher.open("reply",q); throw new AssertionError(); }
        catch (GeneralSecurityException expected) { }
        var b = Base64.getUrlDecoder().decode(q);
        b[b.length-1]^=1;
        try { cipher.open("question",Base64.getUrlEncoder().encodeToString(b)); throw new AssertionError(); }
        catch (GeneralSecurityException expected) { }
        for (String a : List.of("accept","pick-0","pick-2","defer","allow-once","deny")) {
            String value = cipher.seal("reply","id|"+a);
            if (!CloudRelay.decision(cipher,value,"id",5,4).equals(a) ||
                !CloudRelay.decision(cipher,value,"stale",5,4).isEmpty() ||
                !CloudRelay.decision(cipher,value,"id",5,5).isEmpty()) throw new AssertionError();
        }
        var other = new CloudEnvelope(Base64.getEncoder().encodeToString(new byte[32]));
        try { other.open("question",q); throw new AssertionError(); }
        catch (GeneralSecurityException expected) { }
        String shell = """
            {"session_id":"demo","cwd":"/home/test","hook_event_name":"PermissionRequest","tool_name":"Bash","tool_input":{"command":"git status"}}
            """;
        var bash=Hook.parse(shell);
        if(!bash.decision("accept").isEmpty() || !bash.decision("allow-once").contains("allow") ||
           !Hook.parse(shell.replace("Bash","PowerShell")).decision("deny").contains("deny") ||
           Hook.parse(shell.replace("git status","git status; echo hi"))!=null ||
           Hook.parse(shell.replace("git status","x".repeat(65)))!=null ||
           Hook.parse(shell.replace("Bash","Edit"))!=null ||
           !Hook.parse(shell.replace("PermissionRequest","PostToolUse")).key().equals(bash.key())) throw new AssertionError();
        String ask = """
            {"session_id":"demo","cwd":"C:\\\\Test","hook_event_name":"PermissionRequest","tool_name":"AskUserQuestion","tool_input":{"questions":[{"question":"Color?","options":[{"label":"Blue (Recommended)"},{"label":"Green"}]}]}}
            """;
        var prompt=Hook.parse(ask);
        if(!prompt.decision("accept").isEmpty() || !prompt.decision("allow-once").isEmpty() ||
           !prompt.decision("defer").isEmpty() || !prompt.key().equals(Hook.parse(ask.replace("PermissionRequest","PostToolUse")).key()) ||
           !Hook.str(prompt.message(),"project").equals("Test")) throw new AssertionError();
        var plain=Hook.parse(ask.replace(" (Recommended)",""));
        var options=prompt.message().getAsJsonArray("options");
        if(options.size()!=2 || !options.get(0).getAsJsonObject().get("recommended").getAsBoolean() ||
           !Hook.str(options.get(0).getAsJsonObject(),"label").equals("Blue") ||
           plain.message().toString().contains("recommended") ||
           !answer(prompt,"pick-0").equals("Blue (Recommended)") ||
           !answer(prompt,"pick-1").equals("Green") || !answer(plain,"pick-1").equals("Green") ||
           !prompt.decision("pick-2").isEmpty() || !prompt.decision("pick--1").isEmpty() ||
           !bash.decision("pick-0").isEmpty() ||
           Hook.parse(ask.replace("Green","Blue"))!=null ||
           Hook.parse(ask.replace("\"options\"","\"multiSelect\":true,\"options\""))!=null) throw new AssertionError();
        wrapTests();
        System.out.println("Passed encryption, expiry, hook matching, choice, command and wrap-up tests.");
    }
    static void wrapTests() throws Exception {
        var event=com.google.gson.JsonParser.parseString("""
            {"tool_name":"mcp__ccd_turn__wrap_up","tool_input":{"ask":"Which drink?",
             "actions":[{"label":"Tea"},{"label":"Coffee","line":"With milk."}]}}
            """).getAsJsonObject();
        var input=event.getAsJsonObject("tool_input");
        if(WrapUp.question(event,"blocked")!=null || WrapUp.question(event,"all")==null) throw new AssertionError();
        input.addProperty("blocked",true);
        var msg=WrapUp.question(event,"blocked");
        String reply=WrapUp.feedback(msg,"pick-1");
        if(!reply.startsWith("WAKE\n") || !reply.contains("Coffee") || !reply.contains("With milk.")
            || reply.contains("Tea") || !WrapUp.feedback(msg,"pick-2").isEmpty()
            || !WrapUp.feedback(msg,"defer").isEmpty() || WrapUp.question(event,"off")!=null) throw new AssertionError();
        var actions=input.getAsJsonArray("actions");
        actions.remove(1);
        if(WrapUp.question(event,"blocked")==null) throw new AssertionError();
        actions.get(0).getAsJsonObject().addProperty("action","merge");
        if(WrapUp.question(event,"all")!=null) throw new AssertionError();
        actions.get(0).getAsJsonObject().remove("action");
        input.addProperty("steps",true);
        if(WrapUp.question(event,"all")!=null) throw new AssertionError();
        input.remove("steps");
        input.addProperty("ask","Which password?");
        if(WrapUp.question(event,"all")!=null) throw new AssertionError();
        var pending=new WrapUp.Pending("first");
        WrapUp.active.put("a",pending);
        for(String session:List.of("b","a")){
            var prompt=new com.google.gson.JsonObject();
            prompt.addProperty("hook_event_name","UserPromptSubmit");
            prompt.addProperty("session_id",session);
            prompt.addProperty("prompt","<task-notification>report");
            WrapUp.run(prompt.toString(),null,null);
            if(pending.withdrawn().isDone()) throw new AssertionError();
            prompt.addProperty("prompt","new message");
            WrapUp.run(prompt.toString(),null,null);
            if(pending.withdrawn().isDone()!=session.equals("a")) throw new AssertionError();
        }
        var hooks=new com.google.gson.JsonObject();
        if(!Setup.background(hooks,Setup.launcher()+" --wrap") || Setup.background(hooks,Setup.launcher()+" --wrap")
            || !Setup.background(hooks,null) || !hooks.isEmpty()) throw new AssertionError();
    }
    static String answer(Hook.Request request,String action) {
        return com.google.gson.JsonParser.parseString(request.decision(action)).getAsJsonObject()
            .getAsJsonObject("hookSpecificOutput").getAsJsonObject("decision")
            .getAsJsonObject("updatedInput").getAsJsonObject("answers").get("Color?").getAsString();
    }
}
