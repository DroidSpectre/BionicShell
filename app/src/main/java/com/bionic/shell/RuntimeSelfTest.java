package com.bionic.shell;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.concurrent.TimeUnit;

public final class RuntimeSelfTest {
    private RuntimeSelfTest() {
    }

    public static void saveReport(Context context, String result) {
        if (!SharedStorage.isAvailable(context) || !SharedStorage.ensure(context)) {
            return;
        }
        File target = new File(SharedStorage.logs(context), "runtime-test.txt");
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(target), "UTF-8");
            writer.write(result == null ? "" : result);
            writer.flush();
        } catch (IOException ignored) {
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    public static String run(Context context) {
        final StringBuilder output = new StringBuilder();
        Process process = null;
        Thread reader = null;
        try {
            RuntimePaths.ensure(context);
            File script = new File(RuntimeBootstrap.bin(context), "runtime-test");
            ProcessBuilder builder = new ProcessBuilder(
                    "/system/bin/sh", script.getAbsolutePath());
            builder.environment().putAll(RuntimePaths.environmentMap(context));
            process = builder.redirectErrorStream(true).start();
            final Process running = process;
            reader = new Thread(new Runnable() {
                public void run() {
                    BufferedReader input = null;
                    try {
                        input = new BufferedReader(
                                new InputStreamReader(running.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = input.readLine()) != null) {
                            output.append(line).append('\n');
                        }
                    } catch (IOException exception) {
                        output.append("read error: ").append(exception.getMessage()).append('\n');
                    } finally {
                        if (input != null) {
                            try {
                                input.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
            }, "bionicshell-runtime-test");
            reader.start();
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroy();
                output.append("TIMEOUT after 45s\n");
            }
            reader.join(2000L);
            return output.toString();
        } catch (IOException exception) {
            return "runtime check failed: " + exception.getMessage() + "\n" + output;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroy();
            }
            return "runtime check interrupted\n" + output;
        }
    }
}
