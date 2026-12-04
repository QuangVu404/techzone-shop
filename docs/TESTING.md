# Kiểm thử và tái lập

## Dependencies

Chạy ứng dụng theo [startup](STARTUP_GUIDE.md). Browser/test tooling cần host JDK21, Python3.11 và Chromium; Maven/PostgreSQL chạy Docker. Tạo venv (Windows):

```powershell
python -m venv out/browser-test-venv
out/browser-test-venv/Scripts/python.exe -m pip install -r tools/frontend/requirements.txt python-docx
$env:PLAYWRIGHT_BROWSERS_PATH = "$PWD/out/playwright-browsers"
out/browser-test-venv/Scripts/python.exe -m playwright install chromium
```

POSIX dùng `out/browser-test-venv/bin/python`. Đặt JAVA_HOME trỏ JDK21; driver cũng nhận cache `out/jdk21/jdk-21.0.13.1+2`. Không cần JDKhost chỉ để chạy startup.

## Regression độc lập

```powershell
out/browser-test-venv/Scripts/python.exe tools/main_regression.py run --run-id verify-current
```

Chọn run-id mới mỗi lượt. Driver tạo PG/database/credential riêng, nạp canonicalSQL/fixture, chạy `mvn clean verify` và `mvn -Ppostgres-it verify` trong Docker/source read-only, SQL acceptance, migration và unit/PG/browser/HTTP/fault tests. Modelworker dùng checkpoint thật đã ghim. Dừng đúng testservices: `... tools/main_regression.py stop --run-id verify-current`; không xóa DBvolume.

Maven trực tiếp khi host cóJDK21/Maven và DBtest được cấu hình:

```sh
mvn clean verify
mvn -Ppostgres-it verify
```

Theo properties test trong `pom.xml`/`src/test/resources/`; không trỏ datasource development/production. [SQL acceptance](../src/test/sql/techzone_schema_acceptance.sql) chạy `psql -X -v ON_ERROR_STOP=1` sau canonicalDDL trên DBriêng. File fixture chỉ nạp TEST/DEMO hợp lệ.

## Source sạch và hành trình toàncatalog

```powershell
out/browser-test-venv/Scripts/python.exe tools/demo_reproduction_test.py --run-id clean-current --full-journey --catalog-checkout --evidence-dir out/reports/clean-current
```

Harness tạo source tạm byte-identical, DB/index mới và namespace riêng, dùng cache models có sẵn; tự dọn source tạm sau khi dừng container. Không phải phiên bản source thứ hai để phát triển. Ports 18084/18085 phải rảnh. Kiểm 292 SKU TGDD keyword/hybrid/compare/cart/filter, voice/image thật, auth, checkout 3 method, SD09/outbox/inbox, restart và không gửi trùng. `--catalog-checkout` mua toàn bộ 292 SKU nguồn crawl trên DB tạm, không tác động tồn demo đang dùng. Browser loop giữ frozen checkout/idempotency theo UI; khi tạo đơn khác phải bắt đầu yêu cầu mới.

`demo_acceptance.py` có thể kiểm stack đang chạy nhưng sẽ tạo giao dịch hợp lệ/tiêu hao tồn; ưu tiên harness riêng trên. `demo_lifecycle_test.py` kiểm thiếuindex/dependency/worker failure/recovery trong namespace test; xem `--help` trước chạy.

## Catalog và thiết kế

- `catalog_information_check.py`, `catalog_specification_check.py`, `catalog_specification_browser_check.py`: đọc/API/browser completeness; bắt buộc evidence-dir mới dưới `out/reports/`.
- `project_consistency_audit.py`: schema thực/VPP/Java/enums/package/Word inventory; chỉ structural, không chứng minh toàn bộ behavior bằng tênmethod.
- `python tools/check-markdown-links.py`: kiểm link nội bộ.
- `python -m unittest discover -s tools/tests`: launcher/state/enrichment/probe path guards.
- Worker unit tests chạy trong dependencyimage tương ứng: `tools/semantic/test_query_cache.py`, `tools/voice/test_media.py`, `tools/image/test_pixels.py`.
- Evaluation CLI/corpus nằm ở [AI_DESIGN](AI_DESIGN.md), acquisition ở [CATALOG_GOVERNANCE](CATALOG_GOVERNANCE.md).

Giữ regression A01–A13 và FPA-01–07 trong source: UTC2timezone; full-lockdeadline; deny-rule; scheduler/restart; nestedcheckout/Unicode/email; previewconcurrency; verifiedconsistency; subtype mapping; FR12; numericbound; stale cartresponse; continuation/idempotency; aggregate snapshot; terminalrecipient.

## Nghiệm thu hiện hành

Chạy và sinh bằng chứng mới sau khi đổi source; kết quả lịch sử không chứng minh bản hiện tại đạt.

- `tools/main_regression.py run --run-id sync-20261204-v2 --db-port 55471`: Maven unit/PG, SQL acceptance, migration replay, browser/HTTP/fault groups. The hash-pinned photo fixture uses LF via `.gitattributes`; navigation tests identify the header brand uniquely.
- `tools/demo_reproduction_test.py --run-id sync-20261204-v2 --full-journey --catalog-checkout --evidence-dir out/reports/sync-20261204-final-reproduction`: clean byte-identical source and a fresh DB/index, real Keycloak/E5/Whisper/SigLIP, 292 SKU detail/cart/compare/search checks and all 292 SKU checkout across three methods. Stock is sampled immediately before each batch, after earlier journey orders. Replay, current cart, exact totals, stock deltas and FR12 restart must all pass.
- `tools/compatibility_coverage_check.py --evidence-dir out/reports/sync-20261204-live-final`: read-only 292 API coverage, 576 reviewed pairs/150 primary SKUs, real `RANKING` strategy and pinned E5 model version for non-empty results, all recommendation image hashes, exact detail navigation, desktop/mobile and empty sections.
- `tools/project_consistency_audit.py --evidence-dir out/reports/sync-20261204-design-deployed`: structural Java/VPP/SQL/Word inventory. Native `VectorIndex.nearestWithin` is included; the audit does not replace semantic or NFR testing.

Fixture TEST thông thường tắt ranking để kiểm đường `RULES`. `RecommendationRankingIT` bật ranking để kiểm Spring wiring, thứ tự trong tập đủ điều kiện, encoder ngoài transaction DB và fallback khi mất encoder. Unit test kiểm giới hạn ứng viên trước top-K, tách ngưỡng UC01, vector thiếu, ID lạ/trùng, snapshot/model thay đổi và recheck sau ranking. Bộ HTTP còn gọi E5 thật với cờ bật, sau đó dừng worker riêng và kiểm `RULES_FALLBACK` bằng cùng API.

DEMO bật E5 ranking. Lỗi model/index phải trả `RULES_FALLBACK`, modelVersion null và tập đủ điều kiện hiện hành; không tạo cặp chưa xác minh hoặc làm lỗi khởi động app. NFR02, chất lượng relevance và tải đại diện cần đo riêng; kiểm thử chức năng không tự chứng minh các mục tiêu này.

`compatibility_coverage_check.py` mặc định `--workers 1` để kiểm đủ 150 SKU có ranking thật mà không tạo tải song song nhân tạo. Encoder CPU giữ một lượt inference và chờ giới hạn; khi bận có thể trả 503 để API fallback an toàn. Dùng `--workers 4` là kiểm tải và có thể báo không đạt assertion `RANKING` dù compatibility vẫn đúng; không đổi fallback thành thành công AI để che trường hợp này.

Bằng chứng nằm trong `out/reports/`. Sau kiểm tra chỉ dừng/xóa đúng container và tag build tạm có ownership; giữ mọi volume DB, private recovery state và model. Năm image `techzone-main-*:local` thuộc Compose mặc định đang dùng và phải giữ lại.

Lượt chuẩn `sync-20261204-v2` đã đạt 116 unit / 125 PostgreSQL test, SQL acceptance và 9 migration hai vòng, toàn bộ browser/HTTP cùng E5 thật và fallback. `out/reports/sync-20261204-final-reproduction/` có 11 hành trình, đủ 292 SKU checkout qua ba phương thức và FR12 restart. `out/reports/sync-20261204-live-final/` kiểm 576 gợi ý E5/ảnh trên DEMO chính; `sync-20261204-live-filters/` có 106 tổ hợp filter/sort/page. `sync-20261204-design-deployed/` đối chiếu source/Word/VPP/SQL; `sync-20261204-closeout/` tổng hợp bằng chứng và giới hạn. Không dùng các số này thay cho chạy mới khi source tiếp tục thay đổi.
