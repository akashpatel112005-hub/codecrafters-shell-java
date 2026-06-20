import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
public class Main {
    static List<String> builtins = List.of("echo", "exit", "type", "pwd", "cd", "jobs");

    static class Job {
        int id;
        long pid;
        String cmd;
        Process process;

        Job(int id, long pid, String cmd, Process process) {
            this.id = id;
            this.pid = pid;
            this.cmd = cmd;
            this.process = process;
        }
    }

    static List<Job> jobsList = new ArrayList<>();

    static class RawPrintStream extends PrintStream {
        public RawPrintStream(OutputStream out) {
            super(out, true);
        }

        @Override
        public void println(String x) {
            print(x + "\r\n");
        }

        @Override
        public void println() {
            print("\r\n");
        }
    }

    public static void main(String[] args) throws Exception {
        Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty raw -echo </dev/tty"}).waitFor();
        FileInputStream tty = new FileInputStream("/dev/tty");
        PrintStream out = new RawPrintStream(new FileOutputStream("/dev/tty"));
        StringBuilder line = new StringBuilder();
        
        try {
            while (true) {
                checkAndReapJobs(out);

                out.print("$ ");
                out.flush();
                line.setLength(0);
                
                while (true) {
                    int ch = tty.read();
                    if (ch == '\r' || ch == '\n') {
                        out.print("\r\n");
                        out.flush();
                        break;
                    } else if (ch == '\t') {
                        String prefix = line.toString();
                        List<String> matches = getCompletions(prefix);
                        if (matches.size() == 1) {
                            String rest = matches.get(0).substring(prefix.length()) + " ";
                            out.print(rest);
                            out.flush();
                            line.append(rest);
                        } else {
                            out.print("\007");
                            out.flush();
                        }
                    } else if (ch == 3) {
                        out.print("\r\n");
                        out.flush();
                        break;
                    } else if (ch == 4) {
                        return;
                    } else {
                        out.print((char) ch);
                        out.flush();
                        line.append((char) ch);
                    }
                }
                
                String input = line.toString().trim();
                if (input.isEmpty()) continue;
                if (input.equals("exit")) break;
                handleInput(input, out);
            }
        } finally {
            Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty sane </dev/tty"}).waitFor();
        }
    }

    private static void checkAndReapJobs(PrintStream out) {
        List<Job> completedJobs = new ArrayList<>();
        
        for (int i = 0; i < jobsList.size(); i++) {
            Job j = jobsList.get(i);
            
            boolean isDone = !j.process.isAlive();
            if (!isDone) {
                try {
                    isDone = j.process.waitFor(10, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {}
            }
            
            if (isDone) {
                char marker = ' ';
                if (i == jobsList.size() - 1) {
                    marker = '+';
                } else if (i == jobsList.size() - 2) {
                    marker = '-';
                }
                
                String doneCmd = j.cmd.trim();
                if (doneCmd.endsWith("&")) {
                    doneCmd = doneCmd.substring(0, doneCmd.length() - 1).trim();
                }
                out.println(String.format("[%d]%c  %-24s%s", j.id, marker, "Done", doneCmd));
                completedJobs.add(j);
            }
        }
        
        jobsList.removeAll(completedJobs);
    }

    private static List<String> getCompletions(String prefix) {
        List<String> matches = new ArrayList<>();
        for (String b : builtins) {
            if (b.startsWith(prefix)) matches.add(b);
        }
        
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(File.pathSeparator)) {
                File d = new File(dir);
                if (d.isDirectory()) {
                    File[] files = d.listFiles();
                    if (files != null) {
                        for (File f : files) {
                            if (f.canExecute() && f.getName().startsWith(prefix) && !matches.contains(f.getName())) {
                                matches.add(f.getName());
                            }
                        }
                    }
                }
            }
        }
        Collections.sort(matches);
        return matches;
    }

    private static void handleInput(String input, PrintStream out) throws Exception {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        System.setOut(out);
        
        try {
            if (input.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            } else if (input.startsWith("cd ") || input.equals("cd")) {
                String dir = input.length() > 3 ? input.substring(3).trim() : "~";
                if (dir.equals("~")) dir = System.getenv("HOME");
                File file = new File(dir);
                if (!file.isAbsolute()) file = new File(System.getProperty("user.dir"), dir);
                
                if (file.exists() && file.isDirectory()) {
                    System.setProperty("user.dir", file.getCanonicalPath());
                } else {
                    System.out.println("cd: " + dir + ": No such file or directory");
                }
            } else {
                
                List<String> pipelineStrs = splitPipeline(input);
                if (pipelineStrs.size() > 1) {
                    boolean isBackground = false;
                    String lastCmdStr = pipelineStrs.get(pipelineStrs.size() - 1).trim();
                    if (lastCmdStr.endsWith("&")) {
                        isBackground = true;
                        lastCmdStr = lastCmdStr.substring(0, lastCmdStr.length() - 1).trim();
                        pipelineStrs.set(pipelineStrs.size() - 1, lastCmdStr);
                    }
                    
                    List<ProcessBuilder> builders = new ArrayList<>();
                    
                    for (int i = 0; i < pipelineStrs.size(); i++) {
                        String pCmd = pipelineStrs.get(i).trim();
                        if (pCmd.isEmpty()) continue;
                        
                        String redirectOutFile = null;
                        String redirectErrFile = null;
                        boolean appendOut = false;
                        boolean appendErr = false;
                        String cmdInput = pCmd;
                        
                        if (cmdInput.contains(" 2>> ")) { 
                            String[] s = cmdInput.split(" 2>> ", 2); 
                            cmdInput = s[0]; redirectErrFile = s[1].trim(); appendErr = true; 
                        } else if (cmdInput.contains(" 2> ")) { 
                            String[] s = cmdInput.split(" 2> ", 2); 
                            cmdInput = s[0]; redirectErrFile = s[1].trim(); 
                        } else if (cmdInput.contains(" 1>> ")) { 
                            String[] s = cmdInput.split(" 1>> ", 2); 
                            cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; 
                        } else if (cmdInput.contains(" >> ")) { 
                            String[] s = cmdInput.split(" >> ", 2); 
                            cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; 
                        } else if (cmdInput.contains(" 1> ")) { 
                            String[] s = cmdInput.split(" 1> ", 2); 
                            cmdInput = s[0]; redirectOutFile = s[1].trim(); 
                        } else if (cmdInput.contains(" > ")) { 
                            String[] s = cmdInput.split(" > ", 2); 
                            cmdInput = s[0]; redirectOutFile = s[1].trim(); 
                        }
                        
                        List<String> parts = parseArgs(cmdInput);
                        if (parts.isEmpty()) return;
                        
                        String cmdName = parts.get(0);
                        File exec = findInPath(cmdName);
                        if (exec == null) {
                            System.out.println(cmdName + ": command not found");
                            return;
                        }
                        
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.environment().put("PATH", System.getenv("PATH") + File.pathSeparator + exec.getParent());
                        
                        if (redirectErrFile != null) {
                            pb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(new File(redirectErrFile)) : ProcessBuilder.Redirect.to(new File(redirectErrFile)));
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }
                        
                        if (i == 0) pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        
                        if (i == pipelineStrs.size() - 1) {
                            if (redirectOutFile != null) {
                                pb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(new File(redirectOutFile)) : ProcessBuilder.Redirect.to(new File(redirectOutFile)));
                            } else {
                                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            }
                        }
                        
                        builders.add(pb);
                    }
                    
                    if (builders.isEmpty()) return;
                    
                    if (isBackground) {
                        int nextJobId = 1;
                        for (Job j : jobsList) {
                            if (j.id >= nextJobId) nextJobId = j.id + 1;
                        }
                        
                        List<Process> processes = ProcessBuilder.startPipeline(builders);
                        Process lastProcess = processes.get(processes.size() - 1);
                        
                        out.println("[" + nextJobId + "] " + lastProcess.pid());
                        jobsList.add(new Job(nextJobId, lastProcess.pid(), input, lastProcess));
                    } else {
                        Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty sane </dev/tty"}).waitFor();
                        try {
                            List<Process> processes = ProcessBuilder.startPipeline(builders);
                            Process lastProcess = processes.get(processes.size() - 1);
                            lastProcess.waitFor();
                        } finally {
                            Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty raw -echo </dev/tty"}).waitFor();
                        }
                    }
                    return; 
                }

                String redirectOutFile = null;
                String redirectErrFile = null;
                boolean appendOut = false;
                boolean appendErr = false;
                String cmdInput = input;
                
                if (input.contains(" 2>> ")) { 
                    String[] s = input.split(" 2>> ", 2); 
                    cmdInput = s[0]; redirectErrFile = s[1].trim(); appendErr = true; 
                } else if (input.contains(" 2> ")) { 
                    String[] s = input.split(" 2> ", 2); 
                    cmdInput = s[0]; redirectErrFile = s[1].trim(); 
                } else if (input.contains(" 1>> ")) { 
                    String[] s = input.split(" 1>> ", 2); 
                    cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; 
                } else if (input.contains(" >> ")) { 
                    String[] s = input.split(" >> ", 2); 
                    cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; 
                } else if (input.contains(" 1> ")) { 
                    String[] s = input.split(" 1> ", 2); 
                    cmdInput = s[0]; redirectOutFile = s[1].trim(); 
                } else if (input.contains(" > ")) { 
                    String[] s = input.split(" > ", 2); 
                    cmdInput = s[0]; redirectOutFile = s[1].trim(); 
                }
                
                List<String> parts = parseArgs(cmdInput);
                if (parts.isEmpty()) return;

                boolean isBackground = false;
                if (parts.get(parts.size() - 1).equals("&")) {
                    isBackground = true;
                    parts.remove(parts.size() - 1);
                    if (parts.isEmpty()) return; 
                }

                String cmd = parts.get(0);
                
                if (redirectOutFile != null) System.setOut(new PrintStream(new FileOutputStream(redirectOutFile, appendOut)));
                if (redirectErrFile != null) System.setErr(new PrintStream(new FileOutputStream(redirectErrFile, appendErr)));
                
                if (cmd.equals("echo")) {
                    System.out.println(String.join(" ", parts.subList(1, parts.size())));
                } else if (cmd.equals("jobs")) {
                    List<Job> completedJobs = new ArrayList<>();
                    
                    for (int i = 0; i < jobsList.size(); i++) {
                        Job j = jobsList.get(i);
                        char marker = ' ';
                        if (i == jobsList.size() - 1) {
                            marker = '+';
                        } else if (i == jobsList.size() - 2) {
                            marker = '-';
                        }
                        boolean isDone = !j.process.isAlive();
                        if (!isDone) {
                            try {
                                isDone = j.process.waitFor(10, TimeUnit.MILLISECONDS);
                            } catch (InterruptedException e) {}
                        }
                        
                        if (!isDone) {
                            System.out.println(String.format("[%d]%c  %-24s%s", j.id, marker, "Running", j.cmd));
                        } else {
                            String doneCmd = j.cmd.trim();
                            if (doneCmd.endsWith("&")) {
                                doneCmd = doneCmd.substring(0, doneCmd.length() - 1).trim();
                            }
                            System.out.println(String.format("[%d]%c  %-24s%s", j.id, marker, "Done", doneCmd));
                            completedJobs.add(j);
                        }
                    }
                    
                    jobsList.removeAll(completedJobs);
                    
                } else if (cmd.equals("type")) {
                    String typeCmd = parts.size() > 1 ? parts.get(1) : "";
                    if (builtins.contains(typeCmd)) {
                        System.out.println(typeCmd + " is a shell builtin");
                    } else {
                        File exec = findInPath(typeCmd);
                        if (exec != null) System.out.println(typeCmd + " is " + exec.getAbsolutePath());
                        else System.out.println(typeCmd + ": not found");
                    }
                } else {
                    File exec = findInPath(cmd);
                    if (exec != null) {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.inheritIO();
                        if (redirectOutFile != null) {
                            if (appendOut) pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(redirectOutFile)));
                            else pb.redirectOutput(new File(redirectOutFile));
                        }
                        if (redirectErrFile != null) {
                            if (appendErr) pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(redirectErrFile)));
                            else pb.redirectError(new File(redirectErrFile));
                        }
                        pb.environment().put("PATH", System.getenv("PATH") + File.pathSeparator + exec.getParent());
                        
                        if (isBackground) {
                            int nextJobId = 1;
                            for (Job j : jobsList) {
                                if (j.id >= nextJobId) {
                                    nextJobId = j.id + 1;
                                }
                            }
                            
                            Process p = pb.start();
                            out.println("[" + nextJobId + "] " + p.pid());
                            jobsList.add(new Job(nextJobId, p.pid(), cmdInput, p));
                        } else {
                            Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty sane </dev/tty"}).waitFor();
                            try {
                                pb.start().waitFor();
                            } finally {
                                Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty raw -echo </dev/tty"}).waitFor();
                            }
                        }
                    } else {
                        System.out.println(cmd + ": command not found");
                    }
                }
                System.out.flush();
                System.err.flush();
            }
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    private static List<String> splitPipeline(String input) {
        List<String> commands = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false, inDouble = false;
        
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
                current.append(c);
            } else if (inDouble) {
                if (c == '"') inDouble = false;
                else if (c == '\\' && i + 1 < input.length()) {
                    char next = input.charAt(i + 1);
                    if (next == '"' || next == '\\') { 
                        current.append(c); 
                        current.append(next); 
                        i++; 
                        continue; 
                    }
                }
                current.append(c);
            } else {
                if (c == '\\' && i + 1 < input.length()) { 
                    current.append(c); 
                    current.append(input.charAt(i+1)); 
                    i++; 
                } else if (c == '\'') { 
                    inSingle = true; 
                    current.append(c); 
                } else if (c == '"') { 
                    inDouble = true; 
                    current.append(c); 
                } else if (c == '|') { 
                    commands.add(current.toString()); 
                    current.setLength(0); 
                } else { 
                    current.append(c); 
                }
            }
        }
        if (current.length() > 0) commands.add(current.toString());
        return commands;
    }

    private static List<String> parseArgs(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false, inDouble = false;
        
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
                else current.append(c);
            } else if (inDouble) {
                if (c == '"') inDouble = false;
                else if (c == '\\' && i + 1 < input.length()) {
                    char next = input.charAt(i + 1);
                    if (next == '"' || next == '\\') { i++; current.append(next); }
                    else current.append(c);
                } else current.append(c);
            } else {
                if (c == '\\' && i + 1 < input.length()) { i++; current.append(input.charAt(i)); }
                else if (c == '\'') inSingle = true;
                else if (c == '"') inDouble = true;
                else if (c == ' ') { if (current.length() > 0) { args.add(current.toString()); current.setLength(0); } }
                else current.append(c);
            }
        }
        if (current.length() > 0) args.add(current.toString());
        return args;
    }
    private static File findInPath(String cmd) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            File file = new File(dir, cmd);
            if (file.exists() && file.canExecute()) return file;
        }
        return null;
    }
}