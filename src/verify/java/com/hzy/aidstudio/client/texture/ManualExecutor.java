package com.hzy.aidstudio.client.texture;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/** 手动驱动的执行器：测试里把工作线程任务排队，由 runAll 明确决定何时“后台”执行。 */
final class ManualExecutor implements Executor {
    private final Deque<Runnable> queue = new ArrayDeque<>();
    private final AtomicInteger executed = new AtomicInteger();

    @Override
    public void execute(Runnable command) {
        queue.addLast(command);
    }

    int runAll() {
        int n = 0;
        Runnable r;
        while ((r = queue.pollFirst()) != null) {
            r.run();
            executed.incrementAndGet();
            n++;
        }
        return n;
    }

    int runOne() {
        Runnable r = queue.pollFirst();
        if (r == null) return 0;
        r.run();
        executed.incrementAndGet();
        return 1;
    }

    int pending() {
        return queue.size();
    }

    int executed() {
        return executed.get();
    }
}
