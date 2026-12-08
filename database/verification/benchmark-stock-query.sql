WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET SERVEROUTPUT ON
DECLARE n NUMBER;
BEGIN
    SELECT COUNT(*) INTO n FROM user_tables WHERE table_name='FF_BENCH_STOCK';
    IF SYS_CONTEXT('USERENV','SESSION_USER') <> 'FF_TEST_BENCH'
       OR SYS_CONTEXT('USERENV','CURRENT_SCHEMA') <> 'FF_TEST_BENCH' OR n <> 0 THEN
        RAISE_APPLICATION_ERROR(-20180,'Use the empty isolated FF_TEST_BENCH schema');
    END IF;
END;
/
CREATE TABLE ff_bench_stock AS
SELECT LEVEL id, 'M'||TO_CHAR(MOD(LEVEL,100)) material,'G'||TO_CHAR(MOD(LEVEL,4)) grade,
       'TUBE' profile, CASE WHEN MOD(LEVEL,3)=0 THEN 'AVAILABLE' ELSE 'RESERVED' END status,
       3000+MOD(LEVEL,3001) length_mm
FROM dual CONNECT BY LEVEL<=20000;

CREATE INDEX ff_bench_stock_match ON ff_bench_stock(material,grade,profile,status,length_mm);
BEGIN DBMS_STATS.GATHER_TABLE_STATS(USER,'FF_BENCH_STOCK'); END;
/
DECLARE
    full_sum NUMBER:=0;
    indexed_sum NUMBER:=0;
    units NUMBER;
    started NUMBER;
    full_ms NUMBER;
    indexed_ms NUMBER;
BEGIN
    SELECT /*+ FULL(s) */ COUNT(*) INTO units FROM ff_bench_stock s
      WHERE material='M20' AND grade='G0' AND profile='TUBE' AND status='AVAILABLE' AND length_mm>=4000;
    SELECT /*+ INDEX(s ff_bench_stock_match) */ COUNT(*) INTO units FROM ff_bench_stock s
      WHERE material='M20' AND grade='G0' AND profile='TUBE' AND status='AVAILABLE' AND length_mm>=4000;
    started:=DBMS_UTILITY.GET_TIME;
    FOR i IN 1..300 LOOP
      SELECT /*+ FULL(s) */ COUNT(*) INTO units FROM ff_bench_stock s
        WHERE material='M20' AND grade='G0' AND profile='TUBE' AND status='AVAILABLE' AND length_mm>=4000;
      full_sum:=full_sum+units;
    END LOOP;
    full_ms:=(DBMS_UTILITY.GET_TIME-started)*10;
    started:=DBMS_UTILITY.GET_TIME;
    FOR i IN 1..300 LOOP
      SELECT /*+ INDEX(s ff_bench_stock_match) */ COUNT(*) INTO units FROM ff_bench_stock s
        WHERE material='M20' AND grade='G0' AND profile='TUBE' AND status='AVAILABLE' AND length_mm>=4000;
      indexed_sum:=indexed_sum+units;
    END LOOP;
    indexed_ms:=(DBMS_UTILITY.GET_TIME-started)*10;
    IF full_sum<>indexed_sum OR indexed_sum=0 THEN RAISE_APPLICATION_ERROR(-20181,'Benchmark results disagree'); END IF;
    DBMS_OUTPUT.PUT_LINE('rows=20000 trials=300 matching='||units||' full_total_ms='||full_ms||' indexed_total_ms='||indexed_ms);
END;
/
EXPLAIN PLAN SET STATEMENT_ID='FF_FULL' FOR
SELECT /*+ FULL(s) */ COUNT(*) FROM ff_bench_stock s
WHERE material='M20' AND grade='G0' AND profile='TUBE' AND status='AVAILABLE' AND length_mm>=4000;
SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY(NULL,'FF_FULL','BASIC'));
EXPLAIN PLAN SET STATEMENT_ID='FF_INDEX' FOR
SELECT /*+ INDEX(s ff_bench_stock_match) */ COUNT(*) FROM ff_bench_stock s
WHERE material='M20' AND grade='G0' AND profile='TUBE' AND status='AVAILABLE' AND length_mm>=4000;
SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY(NULL,'FF_INDEX','BASIC'));
EXIT SUCCESS
