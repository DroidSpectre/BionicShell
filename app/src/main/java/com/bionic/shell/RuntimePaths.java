package com.bionic.shell;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.Map;

public final class RuntimePaths {
    private static final String PROMPT = "$(case \"$PWD\" in \"$HOME\") printf \"~\";;"
            + " \"$HOME\"/*) printf \"~/%s\" \"${PWD#$HOME/}\";;"
            + " *) printf \"%s\" \"$PWD\";; esac) $ ";

    private RuntimePaths() {
    }

    public static File home(Context context) {
        return context.getFilesDir();
    }

    public static File prefix(Context context) {
        return new File(home(context), "usr");
    }

    public static File models(Context context) {
        return new File(home(context), "models");
    }

    public static File legacyModels(Context context) {
        return new File(home(context), "models");
    }

    public static File logs(Context context) {
        if (SharedStorage.isAvailable(context)) {
            return SharedStorage.logs(context);
        }
        return legacyLogs(context);
    }

    public static File legacyLogs(Context context) {
        return new File(home(context), "logs");
    }

    public static File tmp(Context context) {
        return new File(home(context), "tmp");
    }

    public static void ensure(Context context) throws IOException {
        File[] dirs = new File[] {
                home(context), models(context), logs(context), tmp(context)
        };
        for (int i = 0; i < dirs.length; i++) {
            File dir = dirs[i];
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("cannot create " + dir.getAbsolutePath());
            }
        }
        if (!home(context).canWrite()) {
            throw new IOException("home is not writable: " + home(context).getAbsolutePath());
        }
        ensureSdcardLink(context);
        RuntimeBootstrap.ensure(context);
        writeMkshrc(context);
    }

    private static void ensureSdcardLink(Context context) {
        File link = new File(home(context), "sdcard");
        if (link.exists()) {
            return;
        }
        try {
            Os.symlink("/sdcard", link.getAbsolutePath());
        } catch (ErrnoException ignored) {
        }
    }

    public static String[] environment(Context context) {
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String home = home(context).getAbsolutePath();
        String prefix = prefix(context).getAbsolutePath();
        String root = SharedStorage.isAvailable(context)
                ? SharedStorage.root(context).getAbsolutePath() : home;
        return new String[] {
                "HOME=" + home,
                "PREFIX=" + prefix,
                "TMPDIR=" + tmp(context).getAbsolutePath(),
                // tmux ignores TMPDIR (TMUX_TMPDIR or /tmp); /tmp is
                // unwritable for the app uid ("couldn't create directory
                // /tmp/tmux-<uid>"), so point it at the app tmp dir.
                "TMUX_TMPDIR=" + tmp(context).getAbsolutePath(),
                "BIONIC_ROOT=" + root,
                "PATH=" + prefix + "/bin:/system/bin",
                "SHELL=/system/bin/sh",
                "TERM=xterm-256color",
                // ncurses was configured with build-host terminfo paths
                // that do not exist on-device; point lookup at the prefix.
                "TERMINFO=" + prefix + "/share/terminfo",
                "LANG=C.UTF-8",
                "GLIBC_TUNABLES=glibc.pthread.rseq=0",
                "LD_LIBRARY_PATH=" + nativeDir + ":" + prefix + "/lib",
                // SELinux/W^X denies direct execve of files/ binaries
                // (error 13, probe-verified): preload the exec shim so
                // shell children route prefix execs via linker64.
                "LD_PRELOAD=" + nativeDir + "/libbexec.so",
                "BIONICSHELL_EXEC_SHIM=1",
                "BIONICSHELL_ABI=bionic",
                // Native open() on the FUSE cabinet path fails silently
                // (fd<0); journal to app-private logs instead.
                "BIONICSHELL_SHIM_LOG=" + new File(legacyLogs(context), "shim.log").getAbsolutePath(),
                "BIONICSHELL_PREFIX=" + prefix,
                "BIONICSHELL_NATIVE=" + nativeDir,
                "BIONICSHELL_LAUNCHER=" + nativeDir + "/liblauncher.so",
                "BIONICSHELL_GLIBC_LOADER=" + nativeDir + "/libgloader.so",
                "BIONICSHELL_MUSL_LOADER=" + nativeDir + "/libmloader.so",
                "BIONICSHELL_GLIBC_LIB=" + prefix + "/lib/glibc",
                "BIONICSHELL_MUSL_LIB=" + prefix + "/lib/musl",
                // Prefix CA bundle exists (ca-certificates pkg) but curl/
                // openssl defaults point at nonexistent system paths:
                // HTTPS fails with "unable to get local issuer certificate".
                "SSL_CERT_FILE=" + prefix + "/etc/ssl/certs/ca-certificates.crt",
                "CURL_CA_BUNDLE=" + prefix + "/etc/ssl/certs/ca-certificates.crt",
                "ENV=" + new File(home(context), ".mkshrc").getAbsolutePath(),
                "PWD=" + home,
                "PS1=" + PROMPT
        };
    }

    public static Map<String, String> environmentMap(Context context) {
        Map<String, String> values = new LinkedHashMap<String, String>();
        String[] entries = environment(context);
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i];
            int split = entry.indexOf('=');
            if (split > 0) {
                values.put(entry.substring(0, split), entry.substring(split + 1));
            }
        }
        return values;
    }

    public static void writeMkshrc(Context context) throws IOException {
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        String content = "umask 077\n"
                + "PS1='" + PROMPT + "'\n"
                + "export PS1\n"
                + "alias llama-cli='" + nativeDir + "/liblauncher.so llama-cli'\n"
                + "alias llama-server='" + nativeDir + "/liblauncher.so llama-server'\n"
                + "alias ll='ls -al'\n"
                + "alias dir='ls'\n"
                + "alias sd='cd \"$HOME/sdcard\" 2>/dev/null || cd /sdcard'\n"
                + "alias sdl='ls -al /sdcard'\n"
                 + "alias sdc='cd \"$BIONIC_ROOT\"'\n"
                  + "alias bpm='/system/bin/sh \"$PREFIX/bin/bpm\"'\n"
                  + "command-not-found() { echo \"bionicshell: $1: not found (try: bpm search $1)\" >&2; return 127; }\n"
                  + "binrun() { name=$1; shift; \"" + nativeDir
                 + "/liblauncher.so\" bionic \"$PREFIX"
                 + "/bin/$name\" \"$@\"; }\n"
                 + "alias bash='binrun bash'\n"
                 + "alias jq='binrun jq'\n"
                 + "alias curl='binrun curl'\n"
                 + "alias openssl='binrun openssl'\n"
                 + "alias toybox='binrun toybox'\n"
                 + "bsrun() { name=$1; shift; /system/bin/sh \"$PREFIX/bin/$name\" \"$@\"; }\n"
                + "bionic() { bsrun bionic \"$@\"; }\n"
                + "glibc() { bsrun glibc \"$@\"; }\n"
                + "musl() { bsrun musl \"$@\"; }\n"
                + "shim() { bsrun shim \"$@\"; }\n"
                + "script() { bsrun script \"$@\"; }\n"
                + "hello-bionic() { bsrun hello-bionic \"$@\"; }\n"
                + "hello-glibc() { bsrun hello-glibc \"$@\"; }\n"
                + "hello-musl() { bsrun hello-musl \"$@\"; }\n"
                + "exec-bionic() { bsrun exec-bionic \"$@\"; }\n"
                + "exec-glibc() { bsrun exec-glibc \"$@\"; }\n"
                + "exec-musl() { bsrun exec-musl \"$@\"; }\n"
                + "dns-glibc() { bsrun dns-glibc \"$@\"; }\n"
                + "dns-musl() { bsrun dns-musl \"$@\"; }\n"
                + "runtime-test() { bsrun runtime-test \"$@\"; }\n";
        File target = new File(home(context), ".mkshrc");
        FileOutputStream output = new FileOutputStream(target);
        Writer writer = new OutputStreamWriter(output, "UTF-8");
        try {
            writer.write(content);
            writer.flush();
        } finally {
            writer.close();
        }
    }
}
