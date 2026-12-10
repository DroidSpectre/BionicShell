package com.bionic.shell;

import java.util.ArrayList;
import java.util.List;

public final class LlamaArgs {
    private LlamaArgs() {
    }

    public static List<String> build(String launcherPath, String modelPath, int port,
                                     int contextSize, int threads, int gpuLayers,
                                     String apiKey, Sampling sampling, boolean reasoning) {
        List<String> command = new ArrayList<String>();
        command.add(launcherPath);
        command.add("llama-server");
        command.add("-m");
        command.add(modelPath);
        command.add("-c");
        command.add(String.valueOf(contextSize));
        command.add("--parallel");
        command.add("1");
        command.add("-t");
        command.add(String.valueOf(threads));
        command.add("-ngl");
        command.add(String.valueOf(gpuLayers));
        command.add("--host");
        command.add("127.0.0.1");
        command.add("--port");
        command.add(String.valueOf(port));
        command.add("--api-key");
        command.add(apiKey);
        command.add("--temp");
        command.add(String.valueOf(sampling.getTemperature()));
        command.add("--top-p");
        command.add(String.valueOf(sampling.getTopP()));
        command.add("--top-k");
        command.add(String.valueOf(sampling.getTopK()));
        command.add("--min-p");
        command.add(String.valueOf(sampling.getMinP()));
        command.add("--repeat-penalty");
        command.add(String.valueOf(sampling.getRepeatPenalty()));
        command.add("--presence-penalty");
        command.add(String.valueOf(sampling.getPresencePenalty()));
        command.add("--reasoning");
        command.add(reasoning ? "on" : "off");
        return command;
    }
}
