import java.nio.file.*;
import java.util.UUID;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Kloot {
    static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    static final Path HOME = WINDOWS ? Path.of(System.getenv("LOCALAPPDATA"),"Android","Kloot")
        : Path.of(System.getProperty("user.home"),".config","kloot");
    static final String SAMPLE = """
        {"question":"Which theme?","options":[{"label":"Dark","recommended":true},{"label":"Light"}],"project":"Kloot test"}
        """;
    public static void main(String[] args) {
        String mode = args.length == 0 ? "--hook" : args[0];
        try {
            switch (mode) {
                case "--hook" -> {
                    byte[] data = System.in.readNBytes(1048577);
                    if (data.length<=1048576) try(var relay=new CloudRelay()){
                        System.out.write(Hook.run(new String(data,UTF_8),relay).getBytes(UTF_8));
                        System.out.flush();
                    }
                }
                case "--service" -> Worker.serve();
                case "--install-java-service" -> Setup.switchHooks(true,true);
                case "--ipc","--ipc-wrap","--ipc-status" -> LocalClient.run(mode);
                case "--pair" -> Setup.pair(args);
                case "--install" -> Setup.install();
                case "--install-service" -> Setup.switchHooks(true);
                case "--standalone" -> Setup.switchHooks(false);
                case "--self-test" -> CloudTest.main(args);
                case "--test","--sample","--cloud-test" -> {
                    String result;
                    try(var relay=new CloudRelay()){ result=relay.send(SAMPLE,null,UUID.randomUUID().toString(),false); }
                    System.out.println("Kloot: "+result);
                    if (!result.equals("pick-0") && !result.equals("pick-1") && !result.equals("defer")) System.exit(1);
                }
                default -> throw new IllegalArgumentException("Expected --pair, --install, --self-test, --hook or --test");
            }
        } catch (Exception ex) {
            if (!mode.equals("--hook") && !mode.equals("--ipc") && !mode.equals("--ipc-wrap")) {
                System.err.println("Kloot: "+ex.getClass().getSimpleName()+" "+(ex instanceof java.io.IOException ||
                    ex instanceof IllegalArgumentException ? ex.getMessage() : "Check enrollment, network and gcloud login"));
                System.exit(1);
            }
        }
    }
}
