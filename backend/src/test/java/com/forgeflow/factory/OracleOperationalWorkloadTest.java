package com.forgeflow.factory;

import com.forgeflow.concurrency.PlanningLockRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("oracle")
@EnabledIfEnvironmentVariable(named = "FORGEFLOW_ORACLE_WORKLOAD", matches = "1")
class OracleOperationalWorkloadTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PlanningLockRepository lock;

    @BeforeEach void requireDisposableSchema() {
        String owner=jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM dual",String.class);
        String schema=jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM dual",String.class);
        assertThat(owner).startsWith("FF_TEST_").isEqualTo(schema);
    }

    @Test @Transactional
    void measuresAuthenticatedWorkspaceAndPeriodReads() throws Exception {
        seed();
        var login=mvc.perform(post("/api/v1/session/login").with(csrf()).param("username","manager").param("password","forgeflow-demo"))
            .andExpect(status().isNoContent()).andReturn();
        var session=(MockHttpSession)login.getRequest().getSession(false);
        assertThat(session).isNotNull();
        mvc.perform(workspace(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.orders.length()").value(greaterThanOrEqualTo(300)))
            .andExpect(jsonPath("$.stock.length()").value(greaterThanOrEqualTo(600)))
            .andExpect(jsonPath("$.jobs.length()").value(greaterThanOrEqualTo(120)));
        mvc.perform(period(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.orders.length()").value(100))
            .andExpect(jsonPath("$.revenue").value(25000))
            .andExpect(jsonPath("$.unresolvedCostOrders").value(0));
        long[] workspaces=new long[25], reports=new long[25];
        for (int index=-5;index<25;index++) {
            long workspace=elapsed(workspace(session));
            long report=elapsed(period(session));
            if(index>=0) {
                workspaces[index]=workspace;
                reports[index]=report;
            }
        }
        print("authenticated_factory_workspace",workspaces);
        print("two_month_report",reports);
    }

    @Test
    void measuresPlanningRowLockWaitWithIndependentConnections() throws Exception {
        var tx=new TransactionTemplate(transactions);
        long version=lock.version();
        for(int hold : new int[]{0,100}) {
            var start=new CountDownLatch(1);
            var ready=new CountDownLatch(8);
            var executing=new CountDownLatch(8);
            try(var threads=Executors.newFixedThreadPool(8)) {
                var calls=new ArrayList<java.util.concurrent.Future<Long>>();
                for(int index=0;index<8;index++) {
                    calls.add(threads.submit(()->tx.execute(status->{
                        ready.countDown();
                        try {
                            if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Lock test did not start");
                        } catch(InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                        long now=System.nanoTime();
                        executing.countDown();
                        lock.lockFactory();
                        return System.nanoTime()-now;
                    })));
                }
                assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
                if(hold>0) {
                    tx.executeWithoutResult(status->{
                        lock.lockFactory();
                        start.countDown();
                        try {
                            if(!executing.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Lock clients did not start");
                            Thread.sleep(hold);
                        } catch(InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                    });
                } else start.countDown();
                long[] elapsed=new long[calls.size()];
                for(int index=0;index<calls.size();index++) elapsed[index]=calls.get(index).get(20,TimeUnit.SECONDS);
                print("planning_lock_hold_"+hold+"ms",elapsed);
            } finally {
                start.countDown();
            }
        }
        assertThat(lock.version()).isEqualTo(version);
    }

    private long elapsed(MockHttpServletRequestBuilder request) throws Exception {
        long start=System.nanoTime();
        mvc.perform(request).andExpect(status().isOk());
        return System.nanoTime()-start;
    }

    private MockHttpServletRequestBuilder workspace(MockHttpSession session) {
        return get("/api/v1/factory").session(session);
    }

    private MockHttpServletRequestBuilder period(MockHttpSession session) {
        return get("/api/v1/factory/executive").session(session).param("from","2026-11-01").param("to","2026-12-31");
    }

    private void print(String query,long[] times) {
        Arrays.sort(times);
        System.out.printf("workload=%s samples=%d median_ms=%.3f p95_ms=%.3f max_ms=%.3f%n",
            query,times.length,times[times.length/2]/1_000_000.0,
            times[(int)Math.ceil(times.length*0.95)-1]/1_000_000.0,times[times.length-1]/1_000_000.0);
    }

    private void seed() {
        jdbc.update("""
            INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status,selling_price,quoted_cost)
            SELECT 20000+LEVEL,'Fictional workload '||LEVEL,'WL'||MOD(LEVEL,12),1200,2,
                CASE WHEN LEVEL<=100 THEN 'DISPATCHED' WHEN LEVEL<=120 THEN 'PRODUCED' ELSE 'QUOTED' END,500,310
            FROM dual CONNECT BY LEVEL<=300
            """);
        jdbc.update("""
            INSERT INTO stock_units (id,material,origin_ref,length_mm,cost,status,grade,profile)
            SELECT 20000+LEVEL,'WL'||MOD(LEVEL,12),'WORKLOAD-'||LEVEL,6000,600,
                CASE WHEN LEVEL<=120 THEN 'CONSUMED' ELSE 'AVAILABLE' END,'GRADE','PROFILE'
            FROM dual CONNECT BY LEVEL<=600
            """);
        jdbc.update("""
            INSERT INTO work_orders (code,label,required_skill,material_ready)
            SELECT 'WL-'||LEVEL,'Fictional completed job '||LEVEL,'CUTTING',0 FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO factory_plans (id,status,strategy,saved_version,kerf_mm,work_order)
            SELECT 20000+LEVEL,'CONSUMED','FIRST_FIT',0,3,'WL-'||LEVEL FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO plan_orders (plan_id,order_id,actual_material_cost)
            SELECT 20000+LEVEL,20000+LEVEL,240.60 FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO plan_bars (plan_id,stock_id,remnant_mm)
            SELECT 20000+LEVEL,20000+LEVEL,3594 FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO plan_cuts (plan_id,stock_id,order_id,quantity)
            SELECT 20000+LEVEL,20000+LEVEL,20000+LEVEL,2 FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO assignments (id,work_order,employee_id,machine_id,scheduled_start,scheduled_end,status,created_by,start_epoch,end_epoch)
            SELECT 20000+LEVEL,'WL-'||LEVEL,1+MOD(LEVEL,2),1+MOD(LEVEL,2),DATE '2026-08-01'+LEVEL+9/24,
                DATE '2026-08-01'+LEVEL+10/24,'COMPLETED','fixture',
                (DATE '2026-08-01'-DATE '1970-01-01'+LEVEL)*86400+12600,
                (DATE '2026-08-01'-DATE '1970-01-01'+LEVEL)*86400+16200
            FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO production_runs (assignment_id,active_seconds)
            SELECT 20000+LEVEL,1800+MOD(LEVEL,60) FROM dual CONNECT BY LEVEL<=120
            """);
        jdbc.update("""
            INSERT INTO invoices (id,order_id,reference,status,currency,issued_date,actor)
            SELECT 20000+LEVEL,20000+LEVEL,'WL-INV-'||LEVEL,'ISSUED','INR',
                CASE WHEN MOD(LEVEL,2)=0 THEN DATE '2026-11-15' ELSE DATE '2026-12-15' END,'fixture'
            FROM dual CONNECT BY LEVEL<=100
            """);
        jdbc.update("""
            INSERT INTO invoice_lines (invoice_id,quantity,line_amount)
            SELECT 20000+LEVEL,1,250 FROM dual CONNECT BY LEVEL<=100
            """);
    }
}
