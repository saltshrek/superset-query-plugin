CREATE OR REPLACE PACKAGE analytics.order_utils
  AUTHID DEFINER
AS
  /* Order statuses, and the latest status of an order. */

  c_cancelled CONSTANT VARCHAR2(10) := 'CANCELLED';

  TYPE status_list IS TABLE OF VARCHAR2(20);

  CURSOR open_orders (p_since DATE) IS
    SELECT order_id,
           CASE WHEN status = c_cancelled THEN 'closed' ELSE 'open' END AS state
      FROM orders
     WHERE created_at >= p_since;

  FUNCTION latest_status (p_order_id IN orders.order_id%TYPE)
    RETURN orders.status%TYPE
    DETERMINISTIC;

  FUNCTION latest_status (
    p_order_id IN orders.order_id%TYPE,
    p_as_of    IN TIMESTAMP WITH TIME ZONE := SYSTIMESTAMP
  ) RETURN orders.status%TYPE;

  FUNCTION is_open (p_status VARCHAR2) RETURN NUMBER
    RESULT_CACHE;

  -- Procedures aren't functions.
  PROCEDURE close_order (p_order_id IN NUMBER);

  -- SQL can't call a function with an OUT argument.
  FUNCTION split_status (p_status IN VARCHAR2, p_reason OUT VARCHAR2) RETURN VARCHAR2;

  PRAGMA RESTRICT_REFERENCES (is_open, WNDS);
END order_utils;
/
