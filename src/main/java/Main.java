import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
public class Main {
    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            System.out.flush();
            String input = sc.nextLine().trim();
            if (input.isEmpty()) continue;
            if (input.equals("exit")) {
                break;
            } 
            else if (input.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            } 
            else if (input.startsWith("cd ")) {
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
            else {
                List<String> parts = parseArgs(input);
                String cmd = parts.get(0);

                if (cmd.equals("echo")) {
                    List<String> echoArgs = parts.subList(1, parts.size());
                    System.out.println(String.join(" ", echoArgs));
                } 
                else if (cmd.equals("type")) {
                    String typeCmd = parts.get(1);
                    if (typeCmd.equals("echo") || typeCmd.equals("exit") || typeCmd.equals("type") || typeCmd.equals("pwd") || typeCmd.equals("cd")) {
                        System.out.println(typeCmd + " is a shell builtin");
                    } 
                    else {
                        File exec = findInPath(typeCmd);
                        if (exec != null) {
                            System.out.println(typeCmd + " is " + exec.getAbsolutePath());
                        } 
                        else {
                            System.out.println(typeCmd + ": not found");
                        }
                    }
                } 
                else {
                    File exec = findInPath(cmd);
                    if (exec != null) {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.inheritIO();
                        pb.environment().put("PATH", System.getenv("PATH") + File.pathSeparator + exec.getParent());
                        Process process = pb.start();
                        process.waitFor();
                    } 
                    else {
                        System.out.println(cmd + ": command not found");
                    }
                }
            }
        }
        sc.close();
    }
    private static List<String> parseArgs(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingle) {
                if (c == '\'') {
                    inSingle = false;
                } 
                else {
                    current.append(c);
                }
            } 
            else if (inDouble) {
                if (c == '"') {
                    inDouble = false;
                } 
                else if (c == '\\' && i + 1 < input.length()) {
                    char next = input.charAt(i + 1);
                    if (next == '"' || next == '\\') {
                        i++;
                        current.append(next);
                    } 
                    else {
                        current.append(c);
                    }
                } 
                else {
                    current.append(c);
                }
            } 
            else {
                if (c == '\\' && i + 1 < input.length()) {
                    i++;
                    current.append(input.charAt(i));
                }
                else if (c == '\'') {
                    inSingle = true;
                } 
                else if (c == '"') {
                    inDouble = true;
                } 
                else if (c == ' ') {
                    if (current.length() > 0) {
                        args.add(current.toString());
                        current.setLength(0);
                    }
                } 
                else {
                    current.append(c);
                }
            }
        }
        if (current.length() > 0) {
            args.add(current.toString());
        }
        return args;
    }
    private static File findInPath(String cmd) {
        String path = System.getenv("PATH");
        if (path == null) return null;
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