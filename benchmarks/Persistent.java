import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Synthetic events only. One anonymous pipe per worker, no listening socket. */
public class Persistent {
    static void worker() throws Exception {
        var in=new BufferedReader(new InputStreamReader(System.in,UTF_8));
        System.out.println("BOOT");
        try {
            for(String line;(line=in.readLine())!=null;) {
                if (!Set.of("cached","refresh","process","post").contains(line)) break;
                var input=in.readLine();
                CloudRelay.mode=line;
                Kloot.last=System.nanoTime();
                Hook.run(input);
                System.out.println("DONE");
            }
        } finally { CloudRelay.shutdown(); }
    }

    static final class Client implements AutoCloseable {
        final Process child;
        final BufferedReader from;
        final PrintWriter to;
        Client(String name) throws Exception {
            var pb=new ProcessBuilder(Latency.exe,"-cp","persistent.jar","Persistent","worker")
                .redirectError(ProcessBuilder.Redirect.DISCARD);
            long start=System.nanoTime();
            child=pb.start();
            from=child.inputReader(UTF_8);
            to=new PrintWriter(child.getOutputStream(),true,UTF_8);
            if(!"BOOT".equals(from.readLine())) throw new IOException("Worker failed");
            System.out.println("boot,"+name+","+Latency.ms(System.nanoTime()-start));
        }
        void run(String mode,int i) throws Exception {
            String event=Latency.event.strip().replace("SESSION",UUID.randomUUID().toString());
            if(mode.equals("post")) event=event.replace("PermissionRequest","PostToolUse");
            long start=System.nanoTime(), ready=0;
            to.println(mode+"\n"+event);
            for(String line;(line=from.readLine())!=null;){
                if(line.equals("READY")) ready=System.nanoTime();
                if(line.equals("DONE")){
                    if(mode.equals("post")) ready=System.nanoTime();
                    if(ready==0) throw new IOException("Listener not ready for "+mode);
                    System.out.println(mode+","+i+","+Latency.ms(ready-start));
                    return;
                }
            }
            throw new IOException("Unexpected worker exit: "+mode);
        }
        void memory() throws Exception {
            long pid=child.pid();
            if(Latency.win) {
                var p=new ProcessBuilder("powershell.exe","-NoProfile","-Command",
                    "(Get-Process -Id "+pid+").WorkingSet64").start();
                System.out.println("resident_bytes,"+Long.parseLong(p.inputReader().readLine().trim()));
                p.waitFor();
            } else {
                for(String s:Files.readAllLines(Path.of("/proc/"+pid+"/status")))
                    if(s.startsWith("VmRSS:")) System.out.println("resident_bytes,"+1024L*Long.parseLong(s.split("\\s+")[1]));
            }
        }
        public void close() throws Exception {
            to.close();
            if(!child.waitFor(12,TimeUnit.SECONDS)) child.destroyForcibly();
        }
    }
    public static void main(String[] args) throws Exception {
        if(args[0].equals("worker")){worker(); return;}
        int n=Integer.parseInt(args[0]);
        try(var warm=new Client("reuse"); var single=new Client("process")){
            for(int i=0;i<=n;i++){
                if(i%2==0) Latency.run(i,true);
                single.run("process",i);
                if(i%2==0) warm.run("refresh",i);
                warm.run("cached",i);
                if(i%2!=0) warm.run("refresh",i);
                warm.run("post",i);
                if(i%2!=0) Latency.run(i,true);
            }
            Thread.sleep(3000);
            warm.memory();
            warm.run("cached",n+1);
        }
    }
}
