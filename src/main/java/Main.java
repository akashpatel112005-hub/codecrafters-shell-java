import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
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

    private static void executeBuiltin(String cmd, List<String> parts, String cmdInput) throws Exception {
        if (cmd.equals("exit")) {
            System.exit(0);
        } else if (cmd.equals("echo")) {
            System.out.println(String.join(" ", parts.subList(1, parts.size())));
        } else if (cmd.equals("pwd")) {
            System.out.println(System.getProperty("user.dir"));
        } else if (cmd.equals("cd")) {
            String dir = parts.size() > 1 ? parts.get(1) : "~";
            if (dir.equals("~")) dir = System.getenv("HOME");
            File file = new File(dir);
            if (!file.isAbsolute()) file = new File(System.getProperty("user.dir"), dir);
            
            if (file.exists() && file.isDirectory()) {
                System.setProperty("user.dir", file.getCanonicalPath());
            } else {
                System.out.println("cd: " + dir + ": No such file or directory");
            }
        } else if (cmd.equals("jobs")) {
            List<Job> completedJobs = new ArrayList<>();
            for (int i = 0; i < jobsList.size(); i++) {
                Job j = jobsList.get(i);
                char marker = ' ';
                if (i == jobsList.size() - 1) marker = '+';
                else if (i == jobsList.size() - 2) marker = '-';
                
                boolean isDone = !j.process.isAlive();
                if (!isDone) {
                    try { isDone = j.process.waitFor(10, TimeUnit.MILLISECONDS); } catch (Exception e) {}
                }
                
                if (!isDone) {
                    System.out.println(String.format("[%d]%c  %-24s%s", j.id, marker, "Running", j.cmd));
                } else {
                    String doneCmd = j.cmd.trim();
                    if (doneCmd.endsWith("&")) doneCmd = doneCmd.substring(0, doneCmd.length() - 1).trim();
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
        }
    }

    private static void handleInput(String input, PrintStream out) throws Exception {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        System.setOut(out);
        
        try {
            List<String> pipelineStrs = splitPipeline(input);
            boolean isBackground = false;
            
            String lastCmdStr = pipelineStrs.get(pipelineStrs.size() - 1).trim();
            if (lastCmdStr.endsWith("&")) {
                isBackground = true;
                lastCmdStr = lastCmdStr.substring(0, lastCmdStr.length() - 1).trim();
                pipelineStrs.set(pipelineStrs.size() - 1, lastCmdStr);
            }
            
            if (pipelineStrs.size() > 1) {
                boolean hasBuiltin = false;
                for (String pCmd : pipelineStrs) {
                    String clean = pCmd.trim();
                    if (clean.contains(" 2>> ")) clean = clean.split(" 2>> ", 2)[0];
                    else if (clean.contains(" 2> ")) clean = clean.split(" 2> ", 2)[0];
                    else if (clean.contains(" 1>> ")) clean = clean.split(" 1>> ", 2)[0];
                    else if (clean.contains(" >> ")) clean = clean.split(" >> ", 2)[0];
                    else if (clean.contains(" 1> ")) clean = clean.split(" 1> ", 2)[0];
                    else if (clean.contains(" > ")) clean = clean.split(" > ", 2)[0];
                    
                    List<String> parts = parseArgs(clean);
                    if (!parts.isEmpty() && builtins.contains(parts.get(0))) {
                        hasBuiltin = true;
                        break;
                    }
                }

                boolean saneSet = false;
                if (!isBackground) {
                    Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty sane </dev/tty"}).waitFor();
                    saneSet = true;
                }

                if (!hasBuiltin) {
                    List<ProcessBuilder> builders = new ArrayList<>();
                    try {
                        for (int i = 0; i < pipelineStrs.size(); i++) {
                            String pCmd = pipelineStrs.get(i).trim();
                            if (pCmd.isEmpty()) continue;
                            
                            String redirectOutFile = null;
                            String redirectErrFile = null;
                            boolean appendOut = false;
                            boolean appendErr = false;
                            String cmdInput = pCmd;
                            
                            if (cmdInput.contains(" 2>> ")) { String[] s = cmdInput.split(" 2>> ", 2); cmdInput = s[0]; redirectErrFile = s[1].trim(); appendErr = true; }
                            else if (cmdInput.contains(" 2> ")) { String[] s = cmdInput.split(" 2> ", 2); cmdInput = s[0]; redirectErrFile = s[1].trim(); }
                            else if (cmdInput.contains(" 1>> ")) { String[] s = cmdInput.split(" 1>> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; }
                            else if (cmdInput.contains(" >> ")) { String[] s = cmdInput.split(" >> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; }
                            else if (cmdInput.contains(" 1> ")) { String[] s = cmdInput.split(" 1> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); }
                            else if (cmdInput.contains(" > ")) { String[] s = cmdInput.split(" > ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); }
                            
                            List<String> parts = parseArgs(cmdInput);
                            if (parts.isEmpty()) continue;
                            
                            File exec = findInPath(parts.get(0));
                            if (exec == null) {
                                System.out.println(parts.get(0) + ": command not found");
                                return;
                            }
                            
                            ProcessBuilder pb = new ProcessBuilder(parts);
                            pb.environment().put("PATH", System.getenv("PATH") + File.pathSeparator + exec.getParent());
                            
                            if (redirectErrFile != null) pb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(new File(redirectErrFile)) : ProcessBuilder.Redirect.to(new File(redirectErrFile)));
                            else pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            
                            if (i == 0) pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            
                            if (i == pipelineStrs.size() - 1) {
                                if (redirectOutFile != null) pb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(new File(redirectOutFile)) : ProcessBuilder.Redirect.to(new File(redirectOutFile)));
                                else pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            }
                            
                            builders.add(pb);
                        }
                        
                        if (builders.isEmpty()) return;
                        
                        List<Process> processes = ProcessBuilder.startPipeline(builders);
                        Process lastProcess = processes.get(processes.size() - 1);
                        
                        if (isBackground) {
                            int nextJobId = 1;
                            for (Job j : jobsList) if (j.id >= nextJobId) nextJobId = j.id + 1;
                            System.out.println("[" + nextJobId + "] " + lastProcess.pid());
                            jobsList.add(new Job(nextJobId, lastProcess.pid(), input, lastProcess));
                        } else {
                            for (Process p : processes) {
                                p.waitFor();
                            }
                        }
                    } finally {
                        if (saneSet) {
                            Thread.sleep(20);
                            Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty raw -echo </dev/tty"}).waitFor();
                        }
                    }
                    return;
                }

                InputStream prevOut = null;
                List<Process> externalProcesses = new ArrayList<>();
                
                try {
                    for (int i = 0; i < pipelineStrs.size(); i++) {
                        String pCmd = pipelineStrs.get(i).trim();
                        if (pCmd.isEmpty()) continue;
                        
                        String redirectOutFile = null;
                        String redirectErrFile = null;
                        boolean appendOut = false;
                        boolean appendErr = false;
                        String cmdInput = pCmd;
                        
                        if (cmdInput.contains(" 2>> ")) { String[] s = cmdInput.split(" 2>> ", 2); cmdInput = s[0]; redirectErrFile = s[1].trim(); appendErr = true; }
                        else if (cmdInput.contains(" 2> ")) { String[] s = cmdInput.split(" 2> ", 2); cmdInput = s[0]; redirectErrFile = s[1].trim(); }
                        else if (cmdInput.contains(" 1>> ")) { String[] s = cmdInput.split(" 1>> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; }
                        else if (cmdInput.contains(" >> ")) { String[] s = cmdInput.split(" >> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; }
                        else if (cmdInput.contains(" 1> ")) { String[] s = cmdInput.split(" 1> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); }
                        else if (cmdInput.contains(" > ")) { String[] s = cmdInput.split(" > ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); }
                        
                        List<String> parts = parseArgs(cmdInput);
                        if (parts.isEmpty()) continue;
                        
                        String cmdName = parts.get(0);
                        boolean isBuiltin = builtins.contains(cmdName);
                        
                        if (isBuiltin) {
                            if (prevOut != null) {
                                try { prevOut.close(); } catch (Exception e) {}
                            }
                            
                            ByteArrayOutputStream baos = null;
                            PrintStream currentOut = System.out;
                            PrintStream currentErr = System.err;
                            
                            if (i < pipelineStrs.size() - 1) {
                                baos = new ByteArrayOutputStream();
                                System.setOut(new PrintStream(baos));
                            } else if (redirectOutFile != null) {
                                System.setOut(new PrintStream(new FileOutputStream(redirectOutFile, appendOut)));
                            }
                            
                            if (redirectErrFile != null) {
                                System.setErr(new PrintStream(new FileOutputStream(redirectErrFile, appendErr)));
                            }

                            executeBuiltin(cmdName, parts, cmdInput);
                            System.out.flush();
                            System.err.flush();
                            
                            System.setOut(currentOut);
                            System.setErr(currentErr);
                            
                            if (baos != null) prevOut = new ByteArrayInputStream(baos.toByteArray());
                            else prevOut = null;
                            
                        } else {
                            File exec = findInPath(cmdName);
                            if (exec == null) {
                                System.out.println(cmdName + ": command not found");
                                return;
                            }
                            
                            ProcessBuilder pb = new ProcessBuilder(parts);
                            pb.environment().put("PATH", System.getenv("PATH") + File.pathSeparator + exec.getParent());
                            
                            if (redirectErrFile != null) pb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(new File(redirectErrFile)) : ProcessBuilder.Redirect.to(new File(redirectErrFile)));
                            else pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            
                            if (i == 0) pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            else pb.redirectInput(ProcessBuilder.Redirect.PIPE);
                            
                            if (i == pipelineStrs.size() - 1) {
                                if (redirectOutFile != null) pb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(new File(redirectOutFile)) : ProcessBuilder.Redirect.to(new File(redirectOutFile)));
                                else pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            } else {
                                pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                            }
                            
                            Process p = pb.start();
                            
                            if (i > 0 && prevOut != null) {
                                InputStream finalPrevOut = prevOut;
                                OutputStream pout = p.getOutputStream();
                                new Thread(() -> {
                                    try { 
                                        byte[] buffer = new byte[8192];
                                        int read;
                                        while ((read = finalPrevOut.read(buffer)) != -1) {
                                            pout.write(buffer, 0, read);
                                            pout.flush();
                                        }
                                    } catch (Exception e) {
                                    } finally {
                                        try { finalPrevOut.close(); } catch (Exception e) {}
                                        try { pout.close(); } catch (Exception e) {}
                                    }
                                }).start();
                            } else if (i > 0) {
                                p.getOutputStream().close();
                            }
                            
                            prevOut = p.getInputStream();
                            externalProcesses.add(p);
                            
                            if (i == pipelineStrs.size() - 1 && isBackground) {
                                int nextJobId = 1;
                                for (Job j : jobsList) if (j.id >= nextJobId) nextJobId = j.id + 1;
                                System.out.println("[" + nextJobId + "] " + p.pid());
                                jobsList.add(new Job(nextJobId, p.pid(), input, p));
                            }
                        }
                    }
                    
                    if (!isBackground && !externalProcesses.isEmpty()) {
                        for (Process p : externalProcesses) {
                            p.waitFor();
                        }
                    }
                } finally {
                    if (saneSet) {
                        Thread.sleep(20);
                        Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty raw -echo </dev/tty"}).waitFor();
                    }
                }
            } else {
                String pCmd = pipelineStrs.get(0).trim();
                if (pCmd.isEmpty()) return;
                
                String redirectOutFile = null;
                String redirectErrFile = null;
                boolean appendOut = false;
                boolean appendErr = false;
                String cmdInput = pCmd;
                
                if (cmdInput.contains(" 2>> ")) { String[] s = cmdInput.split(" 2>> ", 2); cmdInput = s[0]; redirectErrFile = s[1].trim(); appendErr = true; }
                else if (cmdInput.contains(" 2> ")) { String[] s = cmdInput.split(" 2> ", 2); cmdInput = s[0]; redirectErrFile = s[1].trim(); }
                else if (cmdInput.contains(" 1>> ")) { String[] s = cmdInput.split(" 1>> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; }
                else if (cmdInput.contains(" >> ")) { String[] s = cmdInput.split(" >> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); appendOut = true; }
                else if (cmdInput.contains(" 1> ")) { String[] s = cmdInput.split(" 1> ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); }
                else if (cmdInput.contains(" > ")) { String[] s = cmdInput.split(" > ", 2); cmdInput = s[0]; redirectOutFile = s[1].trim(); }
                
                List<String> parts = parseArgs(cmdInput);
                if (parts.isEmpty()) return;
                
                String cmdName = parts.get(0);
                boolean isBuiltin = builtins.contains(cmdName);
                
                if (redirectOutFile != null) System.setOut(new PrintStream(new FileOutputStream(redirectOutFile, appendOut)));
                if (redirectErrFile != null) System.setErr(new PrintStream(new FileOutputStream(redirectErrFile, appendErr)));
                
                if (isBuiltin) {
                    executeBuiltin(cmdName, parts, cmdInput);
                    System.out.flush();
                    System.err.flush();
                } else {
                    File exec = findInPath(cmdName);
                    if (exec == null) {
                        System.out.println(cmdName + ": command not found");
                        return;
                    }
                    
                    ProcessBuilder pb = new ProcessBuilder(parts);
                    pb.inheritIO();
                    if (redirectOutFile != null) pb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(new File(redirectOutFile)) : ProcessBuilder.Redirect.to(new File(redirectOutFile)));
                    if (redirectErrFile != null) pb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(new File(redirectErrFile)) : ProcessBuilder.Redirect.to(new File(redirectErrFile)));
                    
                    pb.environment().put("PATH", System.getenv("PATH") + File.pathSeparator + exec.getParent());
                    
                    if (isBackground) {
                        int nextJobId = 1;
                        for (Job j : jobsList) if (j.id >= nextJobId) nextJobId = j.id + 1;
                        Process p = pb.start();
                        System.out.println("[" + nextJobId + "] " + p.pid());
                        jobsList.add(new Job(nextJobId, p.pid(), cmdInput, p));
                    } else {
                        Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty sane </dev/tty"}).waitFor();
                        try { 
                            pb.start().waitFor(); 
                        } finally { 
                            Thread.sleep(20);
                            Runtime.getRuntime().exec(new String[]{"sh", "-c", "stty raw -echo </dev/tty"}).waitFor(); 
                        }
                    }
                }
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