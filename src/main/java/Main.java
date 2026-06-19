import java.io.File;
import java.util.Scanner;
public class Main {
    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            System.out.flush();
            String input = sc.nextLine().trim();

            if (input.equals("exit")){
                break;
            }
            else if (input.equals("pwd")){
                System.out.println(System.getProperty("user.dir"));
            }
            else if (input.startsWith("cd ")){
                String dir = input.substring(3).trim();
                if (dir.equals("~")) {
                    dir = System.getenv("HOME"); 
                }
                File file = new File(dir);
                if (!file.isAbsolute()) {
                    file = new File(System.getProperty("user.dir"), dir);
                }
                if (file.exists() && file.isDirectory()) {
                    System.setProperty("user.dir", file.getCanonicalPath());
                }
                else {
                    System.out.println("cd: " + dir + ": No such file or directory");
                }
            }
            else if (input.startsWith("echo ")){
                System.out.println(input.substring(5));
            } 
            else if (input.startsWith("type ")){
                String cmd = input.substring(5).trim();
                if (cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type") || cmd.equals("pwd") || cmd.equals("cd")) {
                    System.out.println(cmd + " is a shell builtin");
                } 
                else{
                    File exec = findInPath(cmd);
                    if (exec != null){
                        System.out.println(cmd + " is " + exec.getAbsolutePath());
                    } 
                    else{
                        System.out.println(cmd + ": not found");
                    }
                }
            } 
            else {
                String[] parts = input.split(" ");
                File exec = findInPath(parts[0]);
                if (exec != null) {
                    ProcessBuilder pb = new ProcessBuilder(parts);
                    pb.inheritIO();
                    pb.environment().put("PATH", System.getenv("PATH"));
                    Process process = pb.start();
                    process.waitFor();
                } 
                else{
                    System.out.println(parts[0] + ": command not found");
                }
            }
        }
        sc.close();
    }
    private static File findInPath(String cmd) {
        String path = System.getenv("PATH");
        String[] dirs = path.split(File.pathSeparator);
        for (String dir : dirs) {
            File file = new File(dir, cmd);
            if (file.exists() && file.canExecute()) {
                return file;
            }
        }
        return null;
    }
}