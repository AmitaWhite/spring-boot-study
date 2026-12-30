-- 11 답안 — 하나만 찾으면 멈추는 EXISTS
SELECT EXISTS (SELECT 1 FROM orders
                WHERE o_clerk = 'Clerk#000000123'
                  AND o_orderdate >= '1997-01-01') AS has_row;
