CREATE OR REPLACE PACKAGE BODY analytics.order_utils
AS
  -- Private to the package: only in its body.
  FUNCTION normalise (p_status VARCHAR2) RETURN VARCHAR2 IS
  BEGIN
    RETURN UPPER(TRIM(p_status));
  END normalise;

  FUNCTION latest_status (p_order_id IN orders.order_id%TYPE)
    RETURN orders.status%TYPE
    DETERMINISTIC
  IS
    l_status orders.status%TYPE;
  BEGIN
    SELECT status INTO l_status FROM order_events
     WHERE order_id = p_order_id
     ORDER BY event_time DESC FETCH FIRST 1 ROW ONLY;
    RETURN normalise(l_status);
  END latest_status;

  FUNCTION latest_status (
    p_order_id IN orders.order_id%TYPE,
    p_as_of    IN TIMESTAMP WITH TIME ZONE := SYSTIMESTAMP
  ) RETURN orders.status%TYPE IS
  BEGIN
    RETURN latest_status(p_order_id);
  END latest_status;

  FUNCTION is_open (p_status VARCHAR2) RETURN NUMBER RESULT_CACHE IS
  BEGIN
    RETURN CASE WHEN normalise(p_status) = c_cancelled THEN 0 ELSE 1 END;
  END is_open;

  PROCEDURE close_order (p_order_id IN NUMBER) IS
  BEGIN
    NULL;
  END close_order;

  FUNCTION split_status (p_status IN VARCHAR2, p_reason OUT VARCHAR2) RETURN VARCHAR2 IS
  BEGIN
    p_reason := NULL;
    RETURN p_status;
  END split_status;
END order_utils;
/
