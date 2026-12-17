# Composite ordering index experiment

This test-only experiment compares the baseline SQLite quote indexes with three additional composite indexes for source-match, bookmaker, and market-type queries. It records index build time and incremental database bytes, prints SQLite query plans before and after, and verifies every indexed query result against the authoritative JSON query service. The benchmark uses only synthetic offline data; it does not modify production code, access live bookmakers, or write production data.
