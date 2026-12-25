import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.time.Duration;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Optional Java transport for hosts that cannot run the native launcher. */
final class LocalClient {
    static void run(String mode) throws IOException {
        boolean wrap=mode.equals("--ipc-wrap"), status=mode.equals("--ipc-status");
        byte[] data=status?"STATUS".getBytes(UTF_8):System.in.readNBytes(1048577);
        if(data.length==0 || data.length>1048576) return;
        if(!status && new String(data,UTF_8).equals("STATUS")) return;
        byte[] prefix=wrap?"WRAP\n".getBytes(UTF_8):new byte[0];
        try(var socket=SocketChannel.open(StandardProtocolFamily.UNIX)){
            Thread.startVirtualThread(()->{
                try {
                    Thread.sleep(status?Duration.ofSeconds(5):Duration.ofMinutes(32));
                    socket.close();
                } catch(Exception ignored){}
            });
            socket.connect(UnixDomainSocketAddress.of(Worker.endpoint));
            var out=new DataOutputStream(Channels.newOutputStream(socket));
            out.writeInt(prefix.length+data.length);
            out.write(prefix);
            out.write(data);
            var in=new DataInputStream(Channels.newInputStream(socket));
            int size=in.readInt();
            if(size<=0 || size>2097152) return;
            byte[] response=new byte[size];
            in.readFully(response);
            if(!wrap) System.out.write(response);
            else if(new String(response,UTF_8).startsWith("WAKE\n") && size>5){
                System.err.write(response,5,size-5);
                if(!System.err.checkError()) System.exit(2);
            }
        }
        System.out.flush();
    }
}
