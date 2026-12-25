import com.google.gson.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** End-of-turn suggestions are background feedback, never permission decisions. */
final class WrapUp {
    static final String TOOL="mcp__ccd_turn__wrap_up";
    record Settings(String mode, Duration delay) {
        static Settings read(Path path) throws IOException {
            var p=new Properties();
            try(var in=Files.newBufferedReader(path,UTF_8)){p.load(in);}
            String mode=p.getProperty("wrapUpMode","off").strip();
            String delay=p.getProperty("wrapUpDelaySeconds","15").strip();
            if(!Set.of("blocked","all","off").contains(mode) || !delay.matches("[0-9]{1,3}"))
                throw new IOException("Invalid wrap-up settings");
            return new Settings(mode,Duration.ofSeconds(Integer.parseInt(delay)));
        }
    }

    static boolean safe(String text) {
        return !text.isBlank() && !Hook.PRIVATE.matcher(text).find()
            && !text.matches("(?s).*[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}].*");
    }

    static JsonObject question(JsonObject event,String mode) {
        if(!TOOL.equals(Hook.str(event,"tool_name")) || event.has("agent_id")) return null;
        var tool=event.getAsJsonObject("tool_input");
        boolean blocked=new JsonPrimitive(true).equals(tool.get("blocked"));
        if(!"all".equals(mode) && !("blocked".equals(mode) && blocked)) return null;
        String ask=Hook.str(tool,"ask");
        if(!safe(ask) || tool.has("steps") || !tool.has("actions")) return null;
        var actions=tool.getAsJsonArray("actions");
        if(actions.isEmpty() || actions.size()>4) return null;
        var options=new JsonArray();
        var seen=new HashSet<String>();
        for(var item:actions){
            var action=item.getAsJsonObject();
            String label=Hook.str(action,"label"),line=Hook.str(action,"line");
            if(action.has("action") || !safe(label) || !seen.add(label.strip().toLowerCase(Locale.ROOT))
                || (!line.isEmpty() && !safe(line))) return null;
            var option=new JsonObject();
            option.addProperty("label",label);
            if(!line.isBlank()) option.addProperty("description",line);
            options.add(option);
        }
        var msg=new JsonObject();
        msg.addProperty("wrapUp",true);
        msg.addProperty("question",ask);
        msg.add("options",options);
        String project=Hook.str(event,"cwd").replaceFirst("[/\\\\]+$","").replaceFirst("^.*[/\\\\]","");
        if(safe(project)) msg.addProperty("project",project);
        return msg.toString().getBytes(UTF_8).length<=2500 ? msg : null;
    }

    static String feedback(JsonObject msg,String answer){
        var options=msg.getAsJsonArray("options");
        for(int i=0;i<options.size();i++) if(("pick-"+i).equals(answer)){
            var opt=options.get(i).getAsJsonObject();
            var choice=new JsonObject();
            choice.add("question",msg.get("question"));
            choice.add("selection",opt);
            return "WAKE\nThe paired Kloot watch selected this option for your previous wrap_up. "
                +"Ignore if superseded. This is feedback only, never permission to bypass approvals.\n"+choice;
        }
        return "";
    }

    record Pending(String toolId,String id,CompletableFuture<Void> withdrawn) {
        Pending(String toolId){this(toolId,UUID.randomUUID().toString(),new CompletableFuture<>());}
    }
    static final ConcurrentMap<String,Pending> active=new ConcurrentHashMap<>();
    static void cancel(String session,Pending p){
        if(p!=null && active.remove(session,p)) p.withdrawn.complete(null);
    }
    static boolean submit(JsonObject e){
        return "UserPromptSubmit".equals(Hook.str(e,"hook_event_name"))
            && !Hook.str(e,"prompt").stripLeading().startsWith("<task-notification>");
    }
    static String run(String json,CloudRelay relay,SocketChannel channel) throws Exception {
        var event=JsonParser.parseString(json).getAsJsonObject();
        String session=Hook.str(event,"session_id");
        if(session.isBlank() || event.has("agent_id")) return "";
        if(submit(event)){
            cancel(session,active.get(session));
            return "";
        }
        if(!"PostToolUse".equals(Hook.str(event,"hook_event_name"))
            || !TOOL.equals(Hook.str(event,"tool_name"))) return "";
        String toolId=Hook.str(event,"tool_use_id");
        if(toolId.isBlank()) return "";
        var p=new Pending(toolId);
        if(active.compute(session,(k,old)->{
            if(old!=null && old.toolId.equals(toolId)) return old;
            if(old!=null) old.withdrawn.complete(null);
            return p;
        })!=p) return "";
        boolean sending=false;
        try {
            var settings=Settings.read(Timeouts.FILE);
            var msg=question(event,settings.mode);
            if(msg==null) return "";
            // The launcher holds its socket open until the result is delivered.
            Thread.startVirtualThread(()->{
                try {channel.read(ByteBuffer.allocate(1));} catch(IOException ignored){}
                cancel(session,p);
            });
            try {
                p.withdrawn.get(settings.delay.toMillis(),TimeUnit.MILLISECONDS);
                return "";
            } catch(TimeoutException ready) { /* delay elapsed */ }
            if(active.get(session)!=p) return "";
            sending=true;
            String answer=relay.send(msg.toString(),null,p.id,false,p.withdrawn);
            String result=feedback(msg,answer);
            if(!result.isEmpty() && active.remove(session,p)){
                sending=false;
                return result;
            }
            return "";
        } finally {
            cancel(session,p);
            if(sending) Thread.startVirtualThread(()->{
                try {relay.dismiss(p.id);} catch(Exception unavailable){Worker.failures.incrementAndGet();}
            });
        }
    }
}
