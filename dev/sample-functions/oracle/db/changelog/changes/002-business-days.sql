--liquibase formatted sql

--changeset dba:002-business-days endDelimiter:/
-- Weekdays from p_from up to, but not including, p_to.
CREATE OR REPLACE EDITIONABLE FUNCTION analytics.business_days_between (
    p_from IN DATE,
    p_to   IN DATE,
    p_skip IN VARCHAR2 DEFAULT 'SAT,SUN'
) RETURN NUMBER
  DETERMINISTIC
IS
  l_days NUMBER := 0;
  l_day  DATE   := TRUNC(p_from);
BEGIN
  WHILE l_day < TRUNC(p_to) LOOP
    IF INSTR(p_skip, TO_CHAR(l_day, 'DY', 'NLS_DATE_LANGUAGE=ENGLISH')) = 0 THEN
      l_days := l_days + 1;
    END IF;
    l_day := l_day + 1;
  END LOOP;
  RETURN l_days;
END business_days_between;
/
--rollback DROP FUNCTION analytics.business_days_between;
