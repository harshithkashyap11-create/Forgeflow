package com.forgeflow.assignments;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class AssignmentContentionBenchmarkTest {
    private record Attempt(boolean committed, boolean transientFailure, long elapsedNs) {}
    @Autowired AssignmentService assignments;
    @Autowired JdbcTemplate jdbc;

    @Test void measuresIndependentTransactionsAtFourContentionLevels() throws Exception {
        int day=1;
        for (int callers : new int[]{2,5,10,100}) {
            String code="BENCH-"+callers;
            jdbc.update("INSERT INTO work_orders (code,label,required_skill,material_ready) VALUES (?,?,'CUTTING',1)",code,code);
            var start=LocalDateTime.of(2050,4,day++,10,0);
            var command=new AssignmentRequest(code,1L,1L,start,start.plusHours(1));
            var ready=new CountDownLatch(callers);
            var release=new CountDownLatch(1);
            var attempts=new ArrayList<Attempt>();
            long elapsed;
            try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
                var pending=new ArrayList<Future<Attempt>>();
                for (int worker=0;worker<callers;worker++) pending.add(pool.submit(()->{
                    ready.countDown();
                    release.await();
                    long before=System.nanoTime();
                    try {
                        assignments.create(command,"manager");
                        return new Attempt(true,false,System.nanoTime()-before);
                    } catch (AssignmentConflictException conflict) {
                        return new Attempt(false,false,System.nanoTime()-before);
                    } catch (TransientDataAccessException temporaryFailure) {
                        return new Attempt(false,true,System.nanoTime()-before);
                    }
                }));
                assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
                long before=System.nanoTime();
                release.countDown();
                for (var future:pending) attempts.add(future.get(30,TimeUnit.SECONDS));
                elapsed=System.nanoTime()-before;
            }
            assertThat(attempts.stream().filter(Attempt::committed).count()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE work_order=?",Integer.class,code)).isEqualTo(1);
            long[] latencies=attempts.stream().mapToLong(Attempt::elapsedNs).sorted().toArray();
            System.out.printf("assignment_callers=%d committed=1 transient=%d median_ms=%.3f max_ms=%.3f wall_ms=%.3f%n",
                callers,attempts.stream().filter(Attempt::transientFailure).count(),
                latencies[callers/2]/1_000_000.0,latencies[callers-1]/1_000_000.0,elapsed/1_000_000.0);
        }
    }
}
