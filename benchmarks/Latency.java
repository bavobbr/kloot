import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Launch each trial in a new JVM. Child output is restricted to timing records. */
public class Latency {
    static final boolean win=System.getProperty("os.name").startsWith("Windows");
    static final String exe=Path.of(System.getProperty("java.home"),"bin",win?"java.exe":"java").toString();
    static final String event="""
        {"session_id":"bench-SESSION","cwd":"demo","hook_event_name":"PermissionRequest","tool_name":"AskUserQuestion","tool_input":{"questions":[{"question":"Sample color?","options":[{"label":"Blue (Recommended)"},{"label":"Green"}]}]}}
        """;
    static long now(){return System.nanoTime();}
    static String ms(long ns){return String.format(Locale.ROOT,"%.2f",ns/1e6);}
    static void run(int index,boolean full) throws Exception {
        var args=new ArrayList<>(List.of(exe));
        if(full) args.add("-Xlog:startuptime=info:stdout");
        args.addAll(List.of("-jar",full?"timed.jar":"kloot.jar","--hook"));
        var pb=new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD);
        var input=event.replace("SESSION",UUID.randomUUID().toString());
        if(!full) input=input.replace("PermissionRequest","PostToolUse");
        byte[] bytes=input.getBytes(UTF_8);
        long start=now();
        var p=pb.start();
        try {
            try(var out=p.getOutputStream()){out.write(bytes);}
            var reader=p.inputReader(UTF_8);
            long main=0,ready=0; double vm=0;
            var stages=new ArrayList<String>();
            for(String line;(line=reader.readLine())!=null;){
                if(line.contains("Create VM, ")) vm=1000*Double.parseDouble(line.split("Create VM, ")[1].split(" ")[0]);
                if(line.equals("MAIN")) main=now();
                if(line.startsWith("STAGE ")) stages.add(ms(Long.parseLong(line.substring(6))));
                if(line.equals("READY")) ready=now();
            }
            if(!p.waitFor(10,TimeUnit.SECONDS) || p.exitValue()!=0) throw new IOException("child failed");
            if(!full) System.out.println("post,"+index+","+ms(now()-start));
            else if(stages.size()==5 && ready>main && main>start && vm>0)
                System.out.printf(Locale.ROOT,"full,%d,%.2f,%s,%s,%s%n",index,vm,ms(main-start),String.join(",",stages),ms(ready-start));
            else System.out.println("failed,"+index+","+stages.size());
        } finally { if(p.isAlive()) p.destroyForcibly(); }
    }
    public static void main(String[] args) throws Exception {
        for(int i=0;i<=Integer.parseInt(args[0]);i++){
            run(i,true);
            run(i,false);
        }
    }
}
