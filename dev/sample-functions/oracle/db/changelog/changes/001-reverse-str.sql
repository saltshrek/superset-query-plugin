--liquibase formatted sql

--changeset dba:001-reverse-str
--comment: Java's StringBuilder.reverse, published to SQL. The class is loaded with loadjava.
CREATE OR REPLACE FUNCTION analytics.reverse_str (s IN VARCHAR2)
  RETURN VARCHAR2
  DETERMINISTIC
AS LANGUAGE JAVA
  NAME 'com.example.oracle.StrUtil.reverse(java.lang.String) return java.lang.String';
/
--rollback DROP FUNCTION analytics.reverse_str;
