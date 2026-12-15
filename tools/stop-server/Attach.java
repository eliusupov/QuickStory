public class Attach {
    public static void main(String[] a) throws Exception {
        com.sun.tools.attach.VirtualMachine vm = com.sun.tools.attach.VirtualMachine.attach(a[0]);
        vm.loadAgent(a[1]);
        vm.detach();
        System.out.println("loaded");
    }
}
