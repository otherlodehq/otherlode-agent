package com.example.target;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;

public class RoutineJavaTarget {

    public int earlyReturn(String value) {
        if (value == null) return 0;
        return value.length();
    }

    public int guardThrow(int amount) {
        if (amount < 0) throw new IllegalArgumentException("negative amount: " + amount);
        return amount;
    }

    public int tryFinally(boolean flag) {
        int result = 0;
        try {
            result = load().length();
        } finally {
            if (flag) result += 1;
        }
        return result;
    }

    public int caughtGuard(String value) {
        try {
            if (value == null) throw new IllegalArgumentException("missing");
            return value.length();
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    public int caughtGuardThatMayRecover(String value, boolean retryable) {
        try {
            if (value == null) throw new IllegalArgumentException("missing");
            return value.length();
        } catch (IllegalArgumentException e) {
            if (retryable) return -1;
            throw e;
        }
    }

    public int finallyWithLoop(int[] xs, Runnable body) {
        int count = xs.length;
        try {
            body.run();
        } finally {
            for (int i = 0; i < count; i++) {
                if (xs[i] > 3) count--;
            }
        }
        return count;
    }

    public int caughtGuardNestedRecovery(String value) {
        try {
            if (value == null) throw new IllegalArgumentException("missing");
            return value.length();
        } catch (IllegalArgumentException e) {
            try {
                mightThrow();
            } catch (RuntimeException x) {
                return -1;
            }
            throw e;
        }
    }

    private static void mightThrow() {
        Integer.parseInt("1");
    }

    public int caughtGuardFallsThrough(String value, boolean retryable) {
        int n = 0;
        try {
            if (value == null) throw new IllegalArgumentException("missing");
            n = value.length();
        } catch (IllegalArgumentException e) {
            if (!retryable) throw e;
            n = -1;
        }
        return n;
    }

    public int caughtGuardContinues(java.util.List<String> values, boolean retryable) {
        int total = 0;
        for (String value : values) {
            try {
                if (value == null) throw new IllegalArgumentException("missing");
                total += value.length();
            } catch (IllegalArgumentException e) {
                if (retryable) continue;
                throw e;
            }
        }
        return total;
    }

    public int caughtGuardWrapped(String value) {
        try {
            if (value == null) throw new IllegalArgumentException("missing");
            return value.length();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(e);
        }
    }

    public void loopForeverFinally(java.util.concurrent.BlockingQueue<String> queue, boolean running) throws InterruptedException {
        try {
            while (true) {
                queue.take();
            }
        } finally {
            if (running) System.out.println("stopped");
        }
    }

    // @formatter:off
    public void oneLineFinally(java.util.concurrent.BlockingQueue<String> queue, boolean a, boolean b) throws InterruptedException {
        if (a) queue.put("x"); try { while (true) queue.take(); } finally { if (b) System.out.println("stopped"); }
    }
    // @formatter:on

    private boolean fieldA;
    private boolean fieldB;

    // @formatter:off
    public void oneLineFinallyFields(java.util.concurrent.BlockingQueue<String> queue) throws InterruptedException {
        if (fieldA) queue.put("x"); try { while (true) queue.take(); } finally { if (fieldB) System.out.println("stopped"); }
    }
    // @formatter:on

    // @formatter:off
    public void oneLineFinallyLocals(java.util.concurrent.BlockingQueue<String> queue, int n, int m) throws InterruptedException {
        int x = n * 2; int y = m * 3; if (x > 0) queue.put("x"); try { while (true) queue.take(); } finally { if (y > 0) System.out.println("stopped"); }
    }
    // @formatter:on

    public int tryWithResources(StringReader reader, boolean flag) throws Exception {
        try (StringReader resource = reader) {
            return flag ? resource.read() : 2;
        }
    }

    public int tryWithResourcesNew(boolean flag) throws Exception {
        try (StringReader resource = new StringReader("abc")) {
            return flag ? resource.read() : 2;
        }
    }

    public int twoResources(StringReader first, StringReader second) throws Exception {
        try (StringReader a = first; StringReader b = second) {
            return a.read() + b.read();
        }
    }

    public int existingVariable(StringReader reader, boolean flag) throws Exception {
        try (reader) {
            return flag ? reader.read() : 2;
        }
    }

    public int resourceWithCatch(StringReader reader, boolean flag) {
        try (StringReader resource = reader) {
            return flag ? resource.read() : 2;
        } catch (IOException e) {
            return -1;
        }
    }

    public int resourceWithFinally(StringReader reader, boolean flag) throws Exception {
        int result = 0;
        try (StringReader resource = reader) {
            result = flag ? resource.read() : 2;
        } finally {
            result += 1;
        }
        return result;
    }

    public void resourceInLoop(StringReader reader) throws Exception {
        try (StringReader resource = reader) {
            while (true) {
                if (resource.read() < 0) throw new IllegalStateException();
            }
        }
    }

    public int resourceInFinally(StringReader reader, boolean flag) throws Exception {
        int result = 0;
        try {
            result = load().length();
        } finally {
            try (StringReader resource = reader) {
                result += flag ? resource.read() : 2;
            }
        }
        return result;
    }

    public int interfaceResource(AutoCloseable closeable, boolean flag) throws Exception {
        try (AutoCloseable resource = closeable) {
            return flag ? 1 : 2;
        }
    }

    public int resourceWithReturns(StringReader reader, boolean flag) throws Exception {
        try (StringReader resource = reader) {
            if (flag) return resource.read();
            return 2;
        }
    }

    public int resourceInCatch(StringReader reader, boolean flag) throws Exception {
        try {
            return load().length();
        } catch (IllegalStateException e) {
            try (StringReader resource = reader) {
                return flag ? resource.read() : 2;
            }
        }
    }

    public void catchThrowableFlush(StringWriter writer) throws Exception {
        try {
            writer.write(1);
        } catch (Throwable t) {
            if (writer != null) writer.flush();
            throw t;
        }
    }

    private static void note(Throwable first, Throwable second) {
    }

    public int catchThrowableCloseAndNote(StringReader reader) throws Exception {
        try {
            return reader.read();
        } catch (Throwable t) {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable x) {
                    note(t, x);
                }
            }
            throw t;
        }
    }

    public int catchThrowableCloseQuietly(StringReader reader) throws Exception {
        try {
            return reader.read();
        } catch (Throwable t) {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable x) {
                    x.printStackTrace();
                }
            }
            throw t;
        }
    }

    public int catchThrowableClose(StringReader reader) throws Exception {
        try {
            return reader.read();
        } catch (Throwable t) {
            if (reader != null) reader.close();
            throw t;
        }
    }

    public int typedCatch(boolean flag) {
        try {
            return load().length();
        } catch (IllegalStateException e) {
            if (flag) return 1;
            return 2;
        }
    }

    private String load() {
        return "loaded";
    }
}
