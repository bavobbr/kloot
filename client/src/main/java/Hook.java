import com.google.gson.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Claude-facing protocol. No tool text is ever passed to a shell. */
final class Hook {
    static final Pattern RECOMMENDED = Pattern.compile("(?i)\\s+\\(recommended\\)\\s*$");
    static final Pattern PRIVATE = Pattern.compile("(?i)[;&|<>$`]|password|passwd|secret|token|api[_-]?key|authorization|credential|encodedcommand|--?enc\\b|[A-Za-z0-9_]{32,}");
    static String str(JsonObject o,String key) {
        var v=o.get(key);
        if (v==null) return "";
        if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
        return v.getAsString();
    }
    static boolean off(JsonObject o,String name) {
        return !o.has(name) || new JsonPrimitive(false).equals(o.get(name));
    }
    record Request(String key,boolean post,boolean shell,JsonObject tool,JsonObject message,String label) {
        String decision(String action) {
            if (post) return "";
            JsonObject decision=new JsonObject();
            if (shell) {
                if (action.equals("allow-once")) decision.addProperty("behavior","allow");
                else if (action.equals("deny")) {
                    decision.addProperty("behavior","deny");
                    decision.addProperty("message","The user denied this command on their watch.");
                } else return "";
            } else {
                if (!action.equals("accept")) return "";
                JsonObject answers=new JsonObject();
                answers.addProperty(str(message,"question"),label);
                var input=tool.deepCopy();
                input.add("answers",answers);
                decision.addProperty("behavior","allow");
                decision.add("updatedInput",input);
            }
            JsonObject result=new JsonObject(), hook=new JsonObject();
            hook.addProperty("hookEventName","PermissionRequest");
            hook.add("decision",decision);
            result.add("hookSpecificOutput",hook);
            return result.toString();
        }
    }
    static Request parse(String json) throws Exception {
        var event=JsonParser.parseString(json).getAsJsonObject();
        String name=str(event,"hook_event_name"), type=str(event,"tool_name"), session=str(event,"session_id");
        boolean post=Set.of("PostToolUse","PostToolUseFailure").contains(name);
        if ((!post && !name.equals("PermissionRequest")) || session.isBlank()) return null;
        var tool=event.getAsJsonObject("tool_input");
        String cwd=str(event,"cwd");
        String project=cwd.replaceFirst("[/\\\\]+$","").replaceFirst("^.*[/\\\\]","");
        var msg=new JsonObject();
        msg.addProperty("claude",true);
        msg.addProperty("project",project);
        var identity=new JsonArray();
        identity.add(session); identity.add(type);
        boolean shell=type.equals("Bash") || type.equals("PowerShell");
        String label="";
        if (shell) {
            String command=str(tool,"command");
            identity.add(command);
            if (!post && (!command.matches("[ -~]{1,64}") || !command.equals(command.trim())
                || !cwd.matches("[ -~]{1,120}") || PRIVATE.matcher(command).find()
                || !off(tool,"run_in_background") || !off(tool,"dangerouslyDisableSandbox")
                || !Set.of("command","description","timeout","run_in_background","dangerouslyDisableSandbox").containsAll(tool.keySet()))) return null;
            msg.addProperty("shell",type); msg.addProperty("command",command); msg.addProperty("directory",cwd);
        } else if (type.equals("AskUserQuestion")) {
            var qs=tool.getAsJsonArray("questions");
            if (qs.size()!=1 || (!post && tool.has("answers"))) return null;
            var q=qs.get(0).getAsJsonObject();
            String question=str(q,"question");
            identity.add(question);
            var options=q.getAsJsonArray("options");
            if (options.size()<2 || question.isBlank() || question.length()>150 || !off(q,"multiSelect")) return null;
            for (var item:options) {
                var option=item.getAsJsonObject();
                String text=str(option,"label"); identity.add(text);
                if (option.has("preview")) return null;
                var match=RECOMMENDED.matcher(text);
                if (!match.find()) continue;
                if (!label.isEmpty()) return null;
                label=text;
                String suggestion=text.substring(0,match.start()).trim(), description=str(option,"description");
                if (suggestion.isBlank() || suggestion.length()>26 || description.length()>160) return null;
                msg.addProperty("question",question); msg.addProperty("suggestion",suggestion);
                msg.addProperty("description",description);
            }
            if (label.isEmpty()) return null;
        } else return null;
        String key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.toString().getBytes(UTF_8)));
        return new Request(key,post,shell,tool,msg,label);
    }
    static String run(String json,CloudRelay relay) throws Exception {
        var request=parse(json);
        if (request==null) return "";
        Path marker=Kloot.HOME.resolve(request.key()+".pending");
        if (request.post()) {
            if (!Files.exists(marker)) return "";
            long age=System.currentTimeMillis()-Files.getLastModifiedTime(marker).toMillis();
            String id=UUID.fromString(Files.readString(marker)).toString();
            if (Files.deleteIfExists(marker) && age<110000) relay.dismiss(id);
            return "";
        }
        String id=UUID.randomUUID().toString();
        if (Files.exists(marker) && System.currentTimeMillis()-Files.getLastModifiedTime(marker).toMillis()>120000)
            Files.deleteIfExists(marker);
        Path temp=Files.createTempFile(Kloot.HOME,"request-",".tmp");
        try {
            Files.writeString(temp,id);
            Files.createLink(marker,temp);
        } finally { Files.deleteIfExists(temp); }
        try {
            String action=relay.send(request.message().toString(),marker,id);
            String result=request.decision(action);
            if (Files.exists(marker) && Files.readString(marker).equals(id) && Files.deleteIfExists(marker)
                    && !result.isEmpty()) return result+"\n";
            return "";
        } finally {
            if (Files.exists(marker) && Files.readString(marker).equals(id)) Files.deleteIfExists(marker);
        }
    }
}
