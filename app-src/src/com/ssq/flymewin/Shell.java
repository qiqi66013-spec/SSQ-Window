package com.ssq.flymewin;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Runs root shell commands; the small-window operations go through AtmCli. */
public final class Shell {
    private Shell() {
    }

    public static final class Result {
        public final int code;
        public final String out;
        public final String err;

        Result(int code, String out, String err) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.err = err == null ? "" : err;
        }

        public boolean ok() {
            return code == 0;
        }
    }

    public static String quote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    public static Result exec(String command, long timeoutMs) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", command);
            pb.redirectErrorStream(true);
            p = pb.start();
            final InputStream in = p.getInputStream();
            final ByteArrayOutputStream buf = new ByteArrayOutputStream();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] b = new byte[4096];
                    try {
                        int n;
                        while ((n = in.read(b)) > 0) {
                            if (buf.size() < 4 * 1024 * 1024) buf.write(b, 0, n);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "flymewin-sh-read");
            reader.setDaemon(true);
            reader.start();
            boolean finished = p.waitFor(Math.max(500, timeoutMs), TimeUnit.MILLISECONDS);
            if (!finished) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            try {
                reader.join(250);
            } catch (Throwable ignored) {
            }
            String out = buf.toString("UTF-8");
            return new Result(finished ? p.exitValue() : -1, out, "");
        } catch (Throwable t) {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return new Result(-1, "", String.valueOf(t.getMessage()));
        }
    }

    /** Runs the app_process helper as root: no Context needed, hidden APIs allowed. */
    public static Result appProcess(Context ctx, String args, long timeoutMs) {
        String cmd = "CLASSPATH=" + quote(ctx.getPackageCodePath())
                + " exec /system/bin/app_process /system/bin com.ssq.flymewin.shell.AtmCli "
                + args;
        return exec(cmd, timeoutMs);
    }
}
