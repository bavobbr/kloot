import dev.bavon.orbit.CloudEnvelope;
import java.security.*;
import java.util.*;

class CloudTest {
    public static void main(String[] args) throws Exception {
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
        for (String a : List.of("accept","defer","allow-once","deny")) {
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
        if(!prompt.decision("accept").contains("answers") || !prompt.decision("allow-once").isEmpty() ||
           !prompt.decision("defer").isEmpty() || !prompt.key().equals(Hook.parse(ask.replace("PermissionRequest","PostToolUse")).key()) ||
           !Hook.str(prompt.message(),"project").equals("Test")) throw new AssertionError();
        System.out.println("Passed encryption, key isolation, expiry, hook matching and decision tests.");
    }
}
