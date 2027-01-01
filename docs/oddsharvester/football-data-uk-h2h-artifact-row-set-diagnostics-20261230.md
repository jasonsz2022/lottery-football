# Football-Data UK artifact row-set diagnostic matrix (2026-12-30)

Status: **NON-AUTHORITATIVE DIAGNOSTIC ONLY / NOT APPROVED FOR INVENTORY OR PRODUCTION**

## 1. Scope and reproducibility

This worksheet consolidates the exact output emitted by the offline integration test
`FootballDataUkH2HArtifactProvenance20261229IntegrationTest` on commit
`24fb128d19e9943342eedd1afc4d1f53f7a52dd0`.

- GitHub Actions run: https://github.com/jasonsz2022/lottery-football/actions/runs/52757688439
- Job: https://github.com/jasonsz2022/lottery-football/actions/runs/52757688439/job/163290186114
- Test log timestamp: 2026-12-30 13:16:18–13:16:19 UTC
- Prior evidence manifest: `evidence/football-data-uk/artifact-provenance/2026-12-27/registration/manifest.registration.json` (66 records)
- Updated evidence manifest: `evidence/football-data-uk/artifact-provenance/2026-12-29/registration/manifest.registration.json` (12 changed 2627 records)
- Parsed artifacts: 65; quarantined artifacts: 1; diagnostic completed rows: 18356

The 2026-12-29 integration test byte-compares the ten unchanged 2627 artifacts against
the prior archive, parses the 12 changed 2627 artifacts from the newer archive, and
parses the remaining prior-snapshot artifacts. Exactly `2526-E3` is quarantined.

## 2. Digest algorithm and critical limitation

The adapter's `playedMatchSetSha256` algorithm:
1. Parses every completed source row under the supplied date bounds.
2. Computes SHA-256 for each exact raw CSV row.
3. Sorts the row hashes lexicographically.
4. Joins them with a single LF byte between hashes (no trailing LF).
5. Computes SHA-256 over the UTF-8 bytes of that joined string.

**Every digest below was calculated with deliberately broad diagnostic bounds
`1900-01-01..2100-01-01`.** These values are useful reproducibility fingerprints for
the archived completed-row sets, but they are NOT season-scoped expected digests.
They must not be copied into the signed production Inventory. The actual season
date boundaries remain unresolved and must be independently reviewed before
recomputing season-scoped counts/digests.

The `auditRows`, `auditMinDate`, and `auditMaxDate` columns are reviewer manifest
metadata, not publisher-certified totals or season boundaries. They are kept
separate from adapter `completedRows`.

## 3. Per-artifact diagnostic matrix

| Artifact | Raw bytes | Artifact SHA-256 | Manifest audit rows | Manifest min date | Manifest max date | Parsed completed rows (broad bounds) | Candidate row-set SHA-256 (broad bounds) | Adapter status |
|---|---:|---|---:|---|---|---:|---|---|
| 2425-B1 | 158659 | fcc3ec3a7bdd57ec42df76bb03aa1858ee18be88886a379f42b4c7b2e7f5d0eb | 312 | 2024-07-26 | 2025-05-25 | 312 | b4bdd2f5f985932dd9d46f46470e350adedd127f8d68cf3a3c9cbd3d0abfec60 | PARSED |
| 2425-D1 | 156414 | a295c58033cfe6393cbbc28f7db85671839b960c5f1153fd3678e20ad2adb92e | 306 | 2024-08-23 | 2025-05-17 | 306 | d80993135a8223f3a76b52127afaf871339dfc27bef40d5b357bb36e0dd799aa | PARSED |
| 2425-D2 | 157178 | 781b239e26992c92dcace32d59ce2aeb91dfa24fb308b088cb4d6bc404e56ea1 | 306 | 2024-08-02 | 2025-05-18 | 306 | ff3c1c70bd79d67b964e9a24db7635038fdf70d502a7041ba3d880524e06eb67 | PARSED |
| 2425-E0 | 197110 | d0c8ce4a96d886cf60cf101f570f4a3893844226f91c7bd769eb568c49edbfa4 | 380 | 2024-08-16 | 2025-05-25 | 380 | dbbf59e1ebaa380007eeecd1b40a7d65c803563adf0bbe45c71cab934123ed7c | PARSED |
| 2425-E1 | 286983 | f34c340446c916374be66bdc2fb25b87ee7f2662712ca009653d03ac705535f9 | 552 | 2024-08-09 | 2025-05-03 | 552 | 7b162fc374410b586708083adad882093ac59963b7ad7ed378bff8b512a7a5dd | PARSED |
| 2425-E2 | 286638 | d4c0ebde3806714fe01a43935409e803ca35118d746d635480eaf9574d561c49 | 552 | 2024-08-09 | 2025-05-03 | 552 | 023c8183fc9806f08f9720f4c3a93bfc73b4ed4d312b01ed0fce49ea11110294 | PARSED |
| 2425-E3 | 287557 | fd8e1e2483478b14ce7d0cc0317ab4b8fc0abf6e44e76613d855212f8acd760d | 552 | 2024-08-09 | 2025-05-03 | 552 | d0569e47de9490c9e3155efce2a2dfd2230560a4545cfaffb7fc279015696c1d | PARSED |
| 2425-EC | 276264 | efe33452b62a1bc283145dacc5fe22d00f94fde475e263389865a4e45c24dd65 | 552 | 2024-08-10 | 2025-05-05 | 552 | dd0aab0dba5806e415b911b527da9c4fa9e4bf41b4dbdb019000ba2b90cb6b91 | PARSED |
| 2425-F1 | 154703 | fe6ae6a0c30d05f0ac88e0fc4a31452c7203e2b444703dfa941e22f38f20ab63 | 306 | 2024-08-16 | 2025-05-17 | 306 | fc4e772fcb54049130392452e19a64966d059ead376fab562e60a8139b77d526 | PARSED |
| 2425-F2 | 155252 | 0cb8c06cb611e63cd3f393c2a61e4e224efc8bac3d7f6f5532e498e0cb5a3f37 | 306 | 2024-08-16 | 2025-05-10 | 306 | 723de5d5bcf73edc068a5e2209a634d6287c6c9029a2a577c4b3a4a838f13062 | PARSED |
| 2425-G1 | 117759 | b0d0e4a3dc9054083763f205c808720c51cd55034282303e8a9f1d60be8321c9 | 233 | 2024-08-17 | 2025-05-18 | 233 | d56f64df88f900e9cea89a6594258536c96c9a906e0bb0beb4a5ddbe3f11b60f | PARSED |
| 2425-I1 | 191722 | 79d87a5b18771e066ac7419b7876bfd9771a68ca117a9712375d6bc9685abee3 | 380 | 2024-08-17 | 2025-05-25 | 380 | 973747fa96e784ac16d8359d40d92adf5af2dc3b809b0b3b92d18b04bf196e1b | PARSED |
| 2425-I2 | 192674 | ec5aa4ff25da520a1c03a4f6cf7bc87d318acd25b22270fa9e0080d95ac81b7d | 380 | 2024-08-16 | 2025-05-13 | 380 | 87d820a1caee68898561d4c40b3b74292a8313f60c48517caa6848ae9ae49d48 | PARSED |
| 2425-N1 | 155460 | 7f97f0a7fd1f9b2cff6ac09588cdc14fd07f19950cb75e821fa58ab41e541d0a | 306 | 2024-08-09 | 2025-05-18 | 306 | 7c7685d6bce3c5b2be99051cb2b3d4dd5748ad32789496d147962c5e20e36a0c | PARSED |
| 2425-P1 | 153596 | e3cceff81e471c59e72c1f60f81b2e62df21d1a58af167062d4915484da00255 | 306 | 2024-08-09 | 2025-05-17 | 306 | 6b5b49246479945e3e6cec994a2f82fed8ec012f96d8d0773284f984d341d37a | PARSED |
| 2425-SC0 | 118635 | a7e7c7512a04784c8c8d9a82a3bb24a3c67c9a6afa533a661d8fbbbbec293118 | 228 | 2024-08-03 | 2025-05-18 | 228 | 12a9ea7c1d8d5661dde70b678f7de8390b008cddc477e6d4a2b32640e33e0088 | PARSED |
| 2425-SC1 | 93788 | b143cf1d7b88c785fdd08b7ed6c4b9c09198cb8371ccbb0341a0f5b15a6e8328 | 180 | 2024-08-02 | 2025-05-02 | 180 | fd196935db6b34b2179fd7b38eaa641e86ea5a3aab5c6070fc9d58e79314ada9 | PARSED |
| 2425-SC2 | 94833 | ec461780f7761d848a48a6dcc4259feaa452025ca71b11b4349584228f05eec2 | 180 | 2024-08-03 | 2025-05-03 | 180 | 32b5bcbb4791516177158ba1dcf8e01c529fdc1271c228b4407b98b49ff52bb4 | PARSED |
| 2425-SC3 | 94089 | caa183e0b4dfbb68cac3ebd76a4ebeddcd0a2e90a6453d1b357ae76169b45254 | 180 | 2024-08-03 | 2025-05-03 | 180 | 1b05724b9e261fd5c96df2729413c18a881a7438c996308cccd64f5915209700 | PARSED |
| 2425-SP1 | 192863 | c086e96d6a53f6e6c0fce4e35db0d1728c773b4362323da0161a34769e315a36 | 380 | 2024-08-15 | 2025-05-25 | 380 | b9e5c5ac6033aec9ca314f6dcca007a99cbabc995a22f03721aa1bf8a26705e2 | PARSED |
| 2425-SP2 | 230032 | 60a8a03e5a477a10bcea5e31379df089d1927b6e388e333e115274dba78b79a3 | 462 | 2024-08-15 | 2025-06-01 | 462 | fdd0dd38477431939f53dde61c041c16daddea1244f3cea08e3865c3e4585955 | PARSED |
| 2425-T1 | 173297 | fd91680cc815f356c94fdd733078431ca771707305994ec49c5f1270cf9c9f5c | 342 | 2024-08-09 | 2025-06-01 | 342 | e8c5308b4b6df8b595c9f3c967488aed69460aea8e1911cb130504618ac29857 | PARSED |
| 2526-B1 | 158888 | 7ba1d75b2f23ab6bf36952fa61b62e80905e2d38fa059ad389106772aebaf481 | 311 | 2025-07-25 | 2026-05-24 | 311 | 4fa42e1273f1a85904d17ac02cdd8aad537406e5c6196a7a43bad796ea5de749 | PARSED |
| 2526-D1 | 159944 | 618301a4b39918225a8ccc57f0f839d675e1abd92fa3a3ccd9a67acd7c79dd7f | 306 | 2025-08-22 | 2026-05-16 | 306 | f395ba5c02701b8fdd5b736fc915cc88c8d327b8a4fb81825a9469c94bcef318 | PARSED |
| 2526-D2 | 157989 | 8bfb275286d7d620c20c7fdb164e4447e114be3de94b8372b7ac3773d71581ef | 306 | 2025-08-01 | 2026-05-17 | 306 | e14f181a849fe56812805fff7a9e9b821a2120eb470c53128e89887206810484 | PARSED |
| 2526-E0 | 203438 | 3e3a8352f9ada6789c508d6ca184424421fed56a30400904a4a327c583407e62 | 380 | 2025-08-15 | 2026-05-24 | 380 | 81687388267556ed905e04a1c0019f1a8e2715e99272ec9920eedaab2218716f | PARSED |
| 2526-E1 | 294390 | 98954c319950f19158624b17a154ef1c56eb7b8d169ef317f28f06d11d0b9a74 | 552 | 2025-08-08 | 2026-05-02 | 552 | 9cb3d764dd9341c8a16c52419fd6a1fb420bb0dbd9721f868059acad820aec39 | PARSED |
| 2526-E2 | 288636 | 4c96eff8a2f20c5e26015af8609c4f90478ff055f58ab6e137cc3445bf4c67ee | 552 | 2025-08-01 | 2026-05-02 | 552 | e7db25372647a8479845b929b095b07c23644397b71670c8f9fb9cfe54e15f0b | PARSED |
| 2526-E3 | 290077 | eff4fa15cb18857091d1f0666d0b8a6c61eda7a8374feef8f2d8a38244e0e45d | 552 | 2025-08-02 | 2026-05-02 | — | — | QUARANTINED |
| 2526-EC | 276074 | 2372229d616a57f9df3d9a401cd942df8e1909ba67017b3793c6aceaf0becf76 | 552 | 2025-08-09 | 2026-04-25 | 552 | 0734790516d036217d985c02bd46c599c4f1f04a16ce06edfa4c8a5d96165b75 | PARSED |
| 2526-F1 | 158471 | 898b7ddcd373cfe955ae353b1a98cf7f1c8757ca10b69d53039f4e098e88f192 | 306 | 2025-08-15 | 2026-05-17 | 306 | 47b7557711f634658f340917ed2663595d81803e47a42b6778f7cd32b60bd603 | PARSED |
| 2526-F2 | 156238 | dcedf4dd66f3e0ac8efb8ccd2e5489882068e5630c041702b15c1d0fe70c6017 | 306 | 2025-08-09 | 2026-05-09 | 305 | 3a9cfd71b85a8fd47694f80434a68bb60470bab8cb0a3353c256f38e7d78fe9f | PARSED |
| 2526-G1 | 117010 | 0f77e72cb9db8f5dcd298d16f20551a82d018b478fc12a67e065241f05810830 | 236 | 2025-08-23 | 2026-05-21 | 236 | 51842ff8b1c163a27924a0b647ada2e093d0fbfeef7935ee5623a7484c8cbbc9 | PARSED |
| 2526-I1 | 196217 | 709ae279617d16af226312bcceac941e71241745ddaf950bdac2b83afad4fcbb | 380 | 2025-08-23 | 2026-05-24 | 380 | ad857ffda0a379fec663a0dec8f570513c156f43e0c23b79ff75cb703f13d529 | PARSED |
| 2526-I2 | 190966 | ed4bcece92bb8b09aa94768bc77d3529fa29339ec70fa7867a9fbc3ca0954731 | 380 | 2025-08-22 | 2026-05-08 | 380 | 4e88eb62d7e9647e53d57b35d05a00d271be994b10cd7f7b12f7bb90345f0af1 | PARSED |
| 2526-N1 | 158364 | dfb092a866e0df4b4c8fde7778d47f41a4307f5c5ac5a6f55d2276e45c80e604 | 306 | 2025-08-08 | 2026-05-17 | 306 | 52b7fecc3a7068f163096fc40114b1c92db5ba1e124f54c0f6a78eef9a1c0f90 | PARSED |
| 2526-P1 | 157715 | f1353dc7404bfa0d27daa3ca6c164bb450ec20558ee02fffb7160fae182213dc | 306 | 2025-08-08 | 2026-05-16 | 306 | 051166e0b2a660eab5de3ec431ca5cc3b006ed3685977f84aa385d3b0f37a60a | PARSED |
| 2526-SC0 | 118594 | be3c45e08f09a327e3fd5289dd0b362b200f430ed5845cb18df1aca7e3ced2ee | 228 | 2025-08-02 | 2026-05-17 | 228 | 018d0b77525476009cc5b4b91053d017c4e7f0ab442ab37c903870d597c8543e | PARSED |
| 2526-SC1 | 94837 | 75302af065eee1c5c0c7ac3a44054aec4860d3bddcf9b358c4dc9f295058332c | 180 | 2025-08-01 | 2026-05-01 | 180 | 21a2f41b2465b8b8e55b9451f9a15edcbc6c930e23cc032e8854d605657dc046 | PARSED |
| 2526-SC2 | 93536 | 57cc448f55cb427f11f1123fcd551dff3d47a7a73de5a0c147982e15cf15625e | 180 | 2025-08-02 | 2026-05-02 | 180 | ce367724d198fc58b01eb1bd6aff560ab15b632d9442b361abce5f1e51f9ee7d | PARSED |
| 2526-SC3 | 92537 | 06cc5655e2f72c2e6a9bf4520c1fd82ee9ff5e722cdb3d23293d7980e2173959 | 180 | 2025-08-02 | 2026-05-02 | 180 | 7830c4c91da8e4b891e3d0c97b48de81a840dd87a4d6c70a054c1072e0a04c75 | PARSED |
| 2526-SP1 | 197653 | 4ca2e285f3ee0702f6bc55fcaa4f5a15cb3aef6220735a1d15398131e21d63f5 | 380 | 2025-08-15 | 2026-05-24 | 380 | ae5cd3b5005efeb764f35e5f235af3bd2c8289f0098e717fc16771353a5ce16a | PARSED |
| 2526-SP2 | 237701 | 4986060e5c1d55626aef24c4bbeaaea2278b27a0b7696927405705aaa57405de | 462 | 2025-08-15 | 2026-05-31 | 462 | a19b6bc8a4524e6688d301f22062747ee19d1e2b7f98cb4d039bc7357fe9cb3e | PARSED |
| 2526-T1 | 158392 | d35e97d42b53ca870b13683da3998aa2758eeb43280fbe71d5d935bae47cdd23 | 306 | 2025-08-08 | 2026-05-17 | 306 | 797a1503b2415e31ab6f4943a9bddefbbb037162112b6fd31452f11d14673c07 | PARSED |
| 2627-B1 | 68963 | d53aeed422d0a525768c5017ec65901d5071f42c800f410d6ec42c1164fedac5 | 144 | 2026-08-07 | 2026-12-27 | 144 | 45f50f5b1b0bf9115808a387e7ea3b1fce206ecc4bd467a91d05d0049499e9d9 | PARSED |
| 2627-D1 | 60344 | 9e7e19d685694b143e9c4b34b5f9e5be7cc916bdcbda6e4c8b34204196602d33 | 126 | 2026-08-28 | 2026-12-20 | 126 | b6c2d886259ec5202f13e61c885d711a3ca62dc21e1f3ec21d7af2edc0525375 | PARSED |
| 2627-D2 | 69443 | 3fa35fe8f53ce2bd2693c19703c75fdc69d08faf548ee3364f636c4489d530a1 | 144 | 2026-08-07 | 2026-12-20 | 144 | 8c4dd33e0347af015770e78caae9348861451c5cc63c270b51c18b96a38da87e | PARSED |
| 2627-E0 | 83116 | 2125c884226e88408e7c1f8f7878bcf44c5ce3dfc7575193ba151ec881f0e336 | 170 | 2026-08-21 | 2026-12-27 | 170 | 75578b02b268fa935fcdee368889ce190865f343dcbbc05020682f298f8e613f | PARSED |
| 2627-E1 | 134389 | 84790e25ffd2b5f64f090b22fdf515832f56b923788512218f06294ea27c40c8 | 276 | 2026-08-14 | 2026-12-26 | 276 | ed4a9c4d3b0495345110b0de2aa652b51e187fe30552d99df09978f07ca2953c | PARSED |
| 2627-E2 | 119732 | c5083406441ea6767a38826bc5f91a772b7b89d8e646f1035418ab8a8c51049b | 244 | 2026-08-15 | 2026-12-26 | 244 | a0f7c01b38019357a5cffc1520e5278a38092b848a4725b4fd7515a1985e8a67 | PARSED |
| 2627-E3 | 122679 | fa06a7f9d633e2164704576d795bcbb5ca321fae780434cb5bed710dc2ed0da2 | 250 | 2026-08-15 | 2026-12-26 | 250 | 60252df90bf33a202494ca349dd4407125677ea25d330d5b64ed054d01afb848 | PARSED |
| 2627-EC | 137859 | 08a5a546146ba2f8fb4438a5bb65ec1485805d0f3ab91e9fa152f9a38dc72d65 | 287 | 2026-08-08 | 2026-12-28 | 287 | aca5bbff0daa9f006f9bb08f661aa25e80131b0da7ec2af1676ab6666a68a56d | PARSED |
| 2627-F1 | 59999 | 86dd192a6c4c1a86e81a5f6d1d7fb52a161fe7993725aa559db237aee89927eb | 126 | 2026-08-21 | 2026-12-13 | 126 | 66fca898ddaf033439bcbdeb34d8af78ab86ad6aeabc0c43e142a8868f4b89d9 | PARSED |
| 2627-F2 | 64281 | 6ebd7f86b8f2548be09007530b6b38389838371daf39ff007db5cb216f799e8a | 135 | 2026-08-08 | 2026-12-14 | 135 | 45d8c064db82921c6aeef38f67682a629307b4e1ce2e0c27ea184841ceb190ab | PARSED |
| 2627-G1 | 49793 | 21c78c4bca4c37f79d0f2e2f9eade76dc666163dd573f9b301d3425d801ab6c8 | 105 | 2026-08-22 | 2026-12-23 | 105 | 788c6ed0f5b4266dd7a01d6e752a560118c093f955d343fec672ed4cb68aed7a | PARSED |
| 2627-I1 | 75848 | 87c891ce0421128c0a4d456c317d9c4050f04f6a742c3e95a065311b2f5518d0 | 160 | 2026-08-22 | 2026-12-20 | 160 | 8dc6c77d7487aed4e4dd38f29d7e07737b18606df50144baab47cbae8ee66b73 | PARSED |
| 2627-I2 | 90458 | 0a32e4d08ba02cf21df74749d23d4c994320ed7cde26a494aca5c8ec37b436fc | 190 | 2026-08-21 | 2026-12-27 | 190 | f515ff8d7b79462ee0fb7be5da74fc5b32cd53fac778224bd68bc493d9ead613 | PARSED |
| 2627-N1 | 71571 | 6591a062ed4e67258f7cde27ee2e473ca6a99ba385184e7ea974ced5c81e9ceb | 151 | 2026-08-07 | 2026-12-20 | 151 | ca79ef96511f4314e39e04460a55e64308c4be73163a12100ce72a2cf99a3101 | PARSED |
| 2627-P1 | 65295 | 5b71705602ac9dd25dcb2522ec60db2fc7278c24be0a17f56c90f1024486063c | 138 | 2026-08-07 | 2026-12-28 | 138 | fae7f812649bea0855793cec44f298dea6f0a732d48831d29917fbaa6e4b6975 | PARSED |
| 2627-SC0 | 57448 | 44269650862f1eb6318876ddcc90545e07247549bb112c65ea50f2b590242cae | 117 | 2026-07-31 | 2026-12-27 | 117 | df5a6aae65aa0f939bfc44cd6775b0cab152a464aacba5a84197c512ab932bff | PARSED |
| 2627-SC1 | 47819 | 80836d443fedcd10432db570f99487e4813fe2a01da61f8d38fac9507f113792 | 99 | 2026-08-01 | 2026-12-26 | 99 | 29dea7eedbcfbb74cfd5db18152d459fde2cb834f472140cce02ebb0a0beae8d | PARSED |
| 2627-SC2 | 48507 | 3e783e3d7b55d76acce0f2f5bf177af20179712337d1fb1beb08572e09c9e8a3 | 100 | 2026-08-01 | 2026-12-26 | 100 | 419b1d6cbae3217938ffa9e3fbac7c3fd89fa657a9e98f8cfd4a92d9fe3fc5e9 | PARSED |
| 2627-SC3 | 45723 | 978b3c1fe2b4880d75c4a3565f573615dfe639360d4c7dbfd49deb1780a197bf | 94 | 2026-08-01 | 2026-12-26 | 94 | f00a4caa9f2fb40f7f8d5b0e2e196feda9b44ef8d605ec9b7a90fd34da7faea7 | PARSED |
| 2627-SP1 | 81753 | 7cba46bfcd9b539a552cd48981f60739072589bcc38b1785595e982978e0e70b | 172 | 2026-08-15 | 2026-12-21 | 172 | d34358f843ba21c4f10be027dc230d5afa8557872848d4ae7343462192d93e21 | PARSED |
| 2627-SP2 | 98793 | 29b6f64eeb1ac68745c17eafce27ff4166f23e1b224c1477fccdf801f9b92ff8 | 209 | 2026-08-14 | 2026-12-21 | 209 | 47d7d0f7613d580fa7d58881609d74128b2f66cd4f227adef614f319253dded6 | PARSED |
| 2627-T1 | 68481 | b9a5615c8428989f74fa82fb88b0a639210cb77c8d9d5b37f2708ee37ea1915d | 144 | 2026-08-14 | 2026-12-21 | 144 | 2fd340930bb4aaab1be962afcd209a33cd8ec9f30d08fe9d6d58e5686eb3ca4b | PARSED |

## 4. Findings

- Evidence package declarations cover 66 season/division records: 22 divisions across
  `2425`, `2526`, and `2627`.
- The test successfully parsed 65 artifacts and quarantined one (`2526-E3`).
- The parsed 65 artifacts contain 18,356 completed rows under
  the broad diagnostic bounds. This is not a verified 24-month observation-window
  total.
- The ten unchanged `2627` files in the 2026-12-29 archive were byte-identical to
  their 2026-12-27 signed package counterparts.
- A same-count row replacement changes the digest; however, a stable digest only
  proves identity of the supplied row set, not that the publisher's archive is
  complete or that the selected season/division scope is correct.

## 5. Remaining gates

1. Independently establish each season's exact half-open date interval
   `[seasonStartInclusive, seasonEndExclusive)`; do not infer it from the four-digit
   directory code, August convention, or first/last observed match dates.
2. Re-run row counts and row-set digests using those independently reviewed exact
   season intervals; compare against separately reviewed expected counts/digests.
3. Establish that the division inventory includes every competition relevant to
   the target canonical competition throughout the rolling 24-month window.
4. Resolve `2526-E3` from authoritative source evidence or keep it quarantined.
5. Complete independently reviewed competition/team identity mappings and separately
   authorized signer purposes before any production Inventory or identity registry
   is populated.

No production Inventory, source identity mapping, trusted signer scope, production
import, live collection, archive write, or production data write is changed by this
worksheet.
