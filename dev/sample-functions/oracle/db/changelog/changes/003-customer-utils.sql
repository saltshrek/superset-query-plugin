--liquibase formatted sql

--changeset dba:003-customer-utils-spec endDelimiter:/
CREATE OR REPLACE PACKAGE analytics.customer_utils
  AUTHID DEFINER
AS
  -- A customer's segment, from their spend over the last year.
  FUNCTION customer_segment (p_customer_id IN customers.customer_id%TYPE)
    RETURN VARCHAR2;

  -- ... or over the year to p_as_of.
  FUNCTION customer_segment (
    p_customer_id IN customers.customer_id%TYPE,
    p_as_of       IN DATE
  ) RETURN VARCHAR2;

  FUNCTION lifetime_value (p_customer_id IN NUMBER) RETURN NUMBER
    RESULT_CACHE;

  PROCEDURE refresh_segments;
END customer_utils;
/
--rollback DROP PACKAGE analytics.customer_utils;

--changeset dba:003-customer-utils-body endDelimiter:/
CREATE OR REPLACE PACKAGE BODY analytics.customer_utils
AS
  FUNCTION band (p_spend NUMBER) RETURN VARCHAR2 IS
  BEGIN
    RETURN CASE WHEN p_spend >= 1000 THEN 'gold' WHEN p_spend >= 100 THEN 'silver' ELSE 'bronze' END;
  END band;

  FUNCTION customer_segment (
    p_customer_id IN customers.customer_id%TYPE,
    p_as_of       IN DATE
  ) RETURN VARCHAR2 IS
    l_spend NUMBER;
  BEGIN
    SELECT NVL(SUM(amount), 0) INTO l_spend FROM orders
     WHERE customer_id = p_customer_id
       AND ordered_at > ADD_MONTHS(p_as_of, -12) AND ordered_at <= p_as_of;
    RETURN band(l_spend);
  END customer_segment;

  FUNCTION customer_segment (p_customer_id IN customers.customer_id%TYPE) RETURN VARCHAR2 IS
  BEGIN
    RETURN customer_segment(p_customer_id, SYSDATE);
  END customer_segment;

  FUNCTION lifetime_value (p_customer_id IN NUMBER) RETURN NUMBER RESULT_CACHE IS
    l_total NUMBER;
  BEGIN
    SELECT NVL(SUM(amount), 0) INTO l_total FROM orders WHERE customer_id = p_customer_id;
    RETURN l_total;
  END lifetime_value;

  PROCEDURE refresh_segments IS
  BEGIN
    NULL;
  END refresh_segments;
END customer_utils;
/
--rollback DROP PACKAGE BODY analytics.customer_utils;
