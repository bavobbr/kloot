import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One local, user-owned endpoint. No TCP listener and no request bodies in logs. */
final class Worker {
    static final Path dir=Kloot.HOME.resolve("service");
    static final Path endpoint=dir.resolve("relay.sock");
    static final Semaphore slots=new Semaphore(32);
    static final AtomicLong failures=new AtomicLong();
    static volatile String state="starting";
    static final ScheduledThreadPoolExecutor timer=new ScheduledThreadPoolExecutor(1);

    static void handle(SocketChannel channel,CloudRelay relay) {
        var thread=Thread.currentThread();
        var timeout=timer.schedule(()->{
            thread.interrupt();
            try {channel.close();}catch(IOException ignored){}
        },Timeouts.WORKER_LIMIT.toSeconds(),TimeUnit.SECONDS);
        try(channel) {
            var in=new DataInputStream(Channels.newInputStream(channel));
            int n=in.readInt();
            if(n<1 || n>1048576+5) return;
            byte[] data=in.readNBytes(n);
            if(data.length!=n) return;
            String json=new String(data,UTF_8);
            String result="";
            if(json.equals("STATUS")){
                result="pid="+ProcessHandle.current().pid()+" warmup="+state+
                    " lookups="+relay.lookups+" sent="+relay.sends+" lastReadyMs="+relay.readyMs+
                    " wrapPending="+WrapUp.active.size()+" errors="+failures+"\n";
            } else {
                try {
                    if (json.startsWith("WRAP\n")) result=WrapUp.run(json.substring(5),relay,channel);
                    else result=Hook.run(json,relay);
                }
                catch(FileAlreadyExistsException duplicate){ /* another request owns the marker */ }
                catch(Exception e){failures.incrementAndGet();}
            }
            byte[] response=result.getBytes(UTF_8);
            var out=new DataOutputStream(Channels.newOutputStream(channel));
            out.writeInt(response.length); out.write(response); out.flush();
        } catch(IOException disconnected){ /* No automatic decision or replay. */ }
        finally { timeout.cancel(false); slots.release(); }
    }

    static void serve() throws Exception {
        Files.createDirectories(dir);
        if(!Kloot.WINDOWS) Files.setPosixFilePermissions(dir,PosixFilePermissions.fromString("rwx------"));
        timer.setRemoveOnCancelPolicy(true);
        try(var file=FileChannel.open(dir.resolve("worker.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=file.tryLock()){
            if(lock==null) return;
            Files.deleteIfExists(endpoint);
            try(var relay=new CloudRelay();var server=ServerSocketChannel.open(StandardProtocolFamily.UNIX)){
                server.bind(UnixDomainSocketAddress.of(endpoint));
                if(!Kloot.WINDOWS) Files.setPosixFilePermissions(endpoint,PosixFilePermissions.fromString("rw-------"));
                Thread.startVirtualThread(()->{
                    try { relay.warm(); state="ready"; }
                    catch(Exception unavailable){state="offline";} // Normal requests can reconnect later.
                });
                for(;;){
                    var client=server.accept();
                    if(!slots.tryAcquire()){client.close(); continue;}
                    Thread.startVirtualThread(()->handle(client,relay));
                }
            } finally {Files.deleteIfExists(endpoint);}
        } finally {timer.shutdownNow();}
    }
}
