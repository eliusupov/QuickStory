public class ExitAgent {
    public static void agentmain(String a) {
        new Thread(() -> System.exit(0), "exit-agent").start();
    }
}
