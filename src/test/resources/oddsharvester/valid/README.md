# OddsHarvester fixture provenance

These JSON fixtures are copied without transformation from the public OddsHarvester
repository at commit `9ce345646026a0c1f0fd2d71f4b2396c4b107aca`.

- `manchester-city-chelsea-history.json`
  - Source: `tests/integration/fixtures/football/premier-league/manchester-city-chelsea-lMp9YMye/1x2_over_under_2_5_full_time_all_odds_history.json`
  - Source Git blob: `57543b6018a69fbf51c8e5491ac3fde35c47d64c`
  - Includes real 1X2 and OU markets with opening/history blocks.
- `leicester-brentford-over-under.json`
  - Source: `tests/integration/fixtures/football/premier-league/leicester-brentford-xQ77QTN0/over_under_1_5_over_under_2_5_full_time_all.json`
  - Source Git blob: `decd5d3374552f19581f037010d232ddc4c7ad67`

No football Asian Handicap fixture was present in the inspected source commit. AH parsing
is represented by schema support only and is not claimed as validated against a real
football fixture.
