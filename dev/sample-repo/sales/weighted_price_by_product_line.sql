-- Average selling price per product line, each order line weighted by
-- how many units it sold. Calls weighted_avg, one of the database team's
-- functions (dev/sample-functions), so it shows the panel's Functions tab
-- at work; it won't run against the SQLite examples database.
SELECT
  product_line,
  ROUND(weighted_avg(price_each, quantity_ordered), 2) AS avg_unit_price
FROM cleaned_sales_data
GROUP BY product_line
ORDER BY avg_unit_price DESC;
