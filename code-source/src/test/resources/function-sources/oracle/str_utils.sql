--liquibase formatted sql

--changeset dba:str-utils-1
--comment: Java's reverse, published to SQL. The class is loaded with loadjava.
CREATE OR REPLACE FUNCTION analytics.reverse_str (s IN VARCHAR2)
  RETURN VARCHAR2
  DETERMINISTIC
AS LANGUAGE JAVA
  NAME 'com.example.oracle.StrUtil.reverse(java.lang.String) return java.lang.String';
/
--rollback DROP FUNCTION analytics.reverse_str;

--changeset dba:str-utils-2 endDelimiter:/
/*
 * Capitalises each word: 'ACME corp' -> 'Acme Corp'.
 * CREATE FUNCTION in a comment isn't one.
 */
CREATE OR REPLACE EDITIONABLE FUNCTION analytics.initcap_words (
    p_text       IN VARCHAR2,
    p_delimiters IN VARCHAR2 DEFAULT ' -'''
) RETURN VARCHAR2
IS
  l_result VARCHAR2(4000);
BEGIN
  -- Oracle's INITCAP splits on every non-alphanumeric; this splits on p_delimiters only.
  l_result := INITCAP(p_text);
  EXECUTE IMMEDIATE 'CREATE FUNCTION not_this RETURN NUMBER IS BEGIN RETURN 1; END;';
  RETURN l_result;
END initcap_words;
/
--rollback DROP FUNCTION analytics.initcap_words;

--changeset dba:str-utils-3
CREATE OR REPLACE FUNCTION ${schema}.mask_email (p_email VARCHAR2) RETURN VARCHAR2 IS
BEGIN
  RETURN REGEXP_REPLACE(p_email, '(^.).*(@.*$)', '\1***\2');
END;
/
--rollback DROP FUNCTION ${schema}.mask_email;
