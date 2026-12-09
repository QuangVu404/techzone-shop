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

Nghiệm thu tái sinh đầy đủ từ VPP (JDK21/Visual Paradigm18.1, Docker và dependency classpath thật):

```powershell
out/browser-test-venv/Scripts/python.exe tools/demo_reproduction_test.py --run-id vpp-impl-20261204-v1 --from-vpp --vp "C:\Program Files\Visual Paradigm 18.1" --javac out/jdk21/jdk-21.0.13.1+2/bin/javac.exe --verify-generated --full-journey --catalog-checkout --evidence-dir out/reports/vpp-roundtrip-20261204/reproduction
```

Luôn chọn run-id/evidence-dir mới khi chạy lại. `--from-vpp` không copy main Java, assert số Java ban đầu bằng0, sinh đủ166 file từ VPP rồi kiểm tập file/hash. `--verify-generated` chạy driver Maven/PG trên chính workspace source sinh ra; sau đó khởi động DEMO/DB/index riêng và chạy toàn bộ hành trình. Lượt nêu trên đạt **120 unit/129 PG**, 10 migration hai vòng, SQL acceptance47 bảng, **11 hành trình và đủ292 SKU checkout**, replay/stock/FR12 restart. Browser collaborative dùng JWT thật, kiểm HYBRID/ảnh/đúng SKU/consent/revoke/cold-start/dedupe. Database chính không bị mua hoặc reset. Bằng chứng `java-from-vpp.json` ghi initialJavaFiles=0 và sourceReadFromVppOnly=true.

Không truyền `--classpath` thì wrapper tự resolve dependency từ `pom.xml` bằng Maven container tạm; có thể truyền classpath JAR đã kiểm để reuse trong test. Giữ recovery state của Maven/source publication và DB volume sau khi dọn đúng container/tag test. Tooling hiện có 38 test, gồm payload/template tamper, stale UML, rollback ghi lỗi, giữ file ngoài manifest, cache dependency, cấu hình GUI, phát hiện lỗi generator dù exit0 và bỏ file khóa VP khi sao chép workspace. Source và template trong VPP là implementation snapshot minh bạch; kiểm schema/tên type hoặc compile skeleton riêng không thay được nghiệm thu tái sinh này.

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

Lượt kiểm source người dùng vừa xuất trực tiếp bằng Instant Generator, `exported-20261204-v2`, đạt **166/166 file khớp bundle VPP, 120 unit/129 PostgreSQL**, SQL acceptance và 10 migration hai vòng, toàn bộ browser/HTTP/fault groups. Lượt `demo_reproduction_test.py --run-id exported-20261204-v1 --full-journey --catalog-checkout` dùng chính Java vừa xuất (không sinh lại Java) trong workspace tạm byte-identical, đạt **11 hành trình, checkout đủ 292 SKU bằng ba phương thức**, collaborative consent/revoke/cold-start/dedupe và FR12 sau restart. Bằng chứng tại `out/reports/exported-20261204/` và `out/reports/regression/exported-20261204-v2/`; 37 kiểm thử tooling và 18 worker unit test đạt. DEMO chính được cập nhật và kiểm 292 API/576 cặp/150 primary, 15 mẫu browser cùng JWT/HYBRID; đơn, thanh toán, giỏ và tồn kho chính giữ nguyên.

Harness cho phép Visual Paradigm tiếp tục mở: Maven chỉ sao chép SQL chuẩn/migrations cần dùng; reproduction bỏ qua file session `*.vpp.lck` và backup `*.vpp.bak_*`, giữ model VPP và toàn bộ Java. Lượt `exported-20261204-v1` của Maven dừng trước khi kiểm thử vì sao chép file khóa; kết quả chấp nhận là lượt v2 mới sau sửa harness, không lấy log BUILD SUCCESS cũ thay chạy lại.

- `tools/main_regression.py run --run-id sync-20261204-v2 --db-port 55471`: Maven unit/PG, SQL acceptance, migration replay, browser/HTTP/fault groups. The hash-pinned photo fixture uses LF via `.gitattributes`; navigation tests identify the header brand uniquely.
- `tools/demo_reproduction_test.py --run-id sync-20261204-v2 --full-journey --catalog-checkout --evidence-dir out/reports/sync-20261204-final-reproduction`: clean byte-identical source and a fresh DB/index, real Keycloak/E5/Whisper/SigLIP, 292 SKU detail/cart/compare/search checks and all 292 SKU checkout across three methods. Stock is sampled immediately before each batch, after earlier journey orders. Replay, current cart, exact totals, stock deltas and FR12 restart must all pass.
- `tools/compatibility_coverage_check.py --evidence-dir out/reports/sync-20261204-live-final`: read-only 292 API coverage, 576 reviewed pairs/150 primary SKUs, real `RANKING` strategy and pinned E5 model version for non-empty results, all recommendation image hashes, exact detail navigation, desktop/mobile and empty sections.
- `tools/project_consistency_audit.py --evidence-dir out/reports/sync-20261204-design-deployed`: structural Java/VPP/SQL/Word inventory. Native `VectorIndex.nearestWithin` is included; the audit does not replace semantic or NFR testing.

Fixture TEST thông thường tắt ranking để kiểm đường `RULES`. `RecommendationRankingIT` bật ranking để kiểm Spring wiring, thứ tự trong tập đủ điều kiện, encoder ngoài transaction DB và fallback khi mất encoder. Unit test kiểm giới hạn ứng viên trước top-K, tách ngưỡng UC01, vector thiếu, ID lạ/trùng, snapshot/model thay đổi và recheck sau ranking. Bộ HTTP còn gọi E5 thật với cờ bật, sau đó dừng worker riêng và kiểm `RULES_FALLBACK` bằng cùng API.

DEMO bật E5 ranking. Lỗi model/index phải trả `RULES_FALLBACK`, modelVersion null và tập đủ điều kiện hiện hành; không tạo cặp chưa xác minh hoặc làm lỗi khởi động app. NFR02, chất lượng relevance và tải đại diện cần đo riêng; kiểm thử chức năng không tự chứng minh các mục tiêu này.

`compatibility_coverage_check.py` mặc định `--workers 1` để kiểm đủ 150 SKU có ranking thật mà không tạo tải song song nhân tạo. Encoder CPU giữ một lượt inference và chờ giới hạn; khi bận có thể trả 503 để API fallback an toàn. Dùng `--workers 4` là kiểm tải và có thể báo không đạt assertion `RANKING` dù compatibility vẫn đúng; không đổi fallback thành thành công AI để che trường hợp này.

Bằng chứng nằm trong `out/reports/`. Sau kiểm tra chỉ dừng/xóa đúng container và tag build tạm có ownership; giữ mọi volume DB, private recovery state và model. Năm image `techzone-main-*:local` thuộc Compose mặc định đang dùng và phải giữ lại.

## Bằng chứng collaborative và skeleton trước implementation bundle

Các số lượng type/test dưới đây ghi nhận những lượt chạy trước đó. Cấu hình hiện tại là **167 compilation unit / 271 type** (gồm `CodPayment` và `PaymentMethod.COD`), **37 lớp ORM** trên Class Design, và **38 test tooling**; lượt `main_regression.py` (`domain-enhancements-20261209-v5`) đạt **125 unit / 129 PG**, 10 migration hai vòng, SQL acceptance, 11 hành trình trình duyệt và 18 nhóm fault/gateway/UI. Nghiệm thu source xuất trực tiếp bằng GUI trước đó nằm trong mục Nghiệm thu hiện hành ở trên. Một số cache build/output thử nghiệm cũ đã được dọn; log/results và private recovery state được giữ. Chạy lại bằng run-id mới.

Kiểm tra VPP/Instant Generator sau lượt collaborative: `out/reports/vpp-generator-20261204/` có đầu ra **Instant Generator nguyên bản**, 119 file/154 type gồm 35 nested DTO, 13 enum đúng literal; javac21 biên dịch không lỗi với dependency thật. Cũng kiểm generator có scope rõ ràng, chặn ghi vào src và generic/array/DTO dependency. `JavaContractInventory.java` phân tích source và mã sinh bằng javac để đối chiếu chữ ký. Đây là kiểm skeleton thiết kế; không dùng kết quả này thay kiểm nghiệp vụ của application implementation.

Lượt `main_regression.py verify --run-id vpp-20261204 --db-port 55476` đạt 120 unit/129 PG, SQL acceptance và 10 migration hai vòng trên DB riêng. Tooling khi đó đạt 24 test. Đối chiếu 323 chữ ký mã sinh (319 khai báo + 4 gateway default kế thừa) không lệch kiểu tham số/return/static/visibility; 166 source phục hồi khớp từng SHA-256 với manifest trước khi bị generate đè. Báo cáo `out/reports/vpp-generator-20261204/final-result.json` và JUnit tại `out/reports/regression/vpp-20261204/`.

Lượt 2026-12-04 sau bổ sung UC12/FR06:

- `main_regression.py verify --run-id cf-20261204-v4 --db-port 55475`: **120 unit / 129 PostgreSQL**, SQL acceptance 47 bảng và 10 migration chạy hai vòng. Kiểm CF/cosine/RRF, ID ngoài tập, consent/ownership/dedupe/cooldown, cart sau commit, peer ACTIVE, purchase CONFIRMED sau consent và giới hạn 90 ngày.
- `main_regression.py prepare` và `full --run-id cf-20261204-v3`: toàn bộ browser/HTTP/fault groups đạt, gồm E5 thật và RULES_FALLBACK, giữ A01–A13/FPA-01–07. Lượt v3 được chuẩn bị trước thay đổi cuối của nhánh CF; static resource đã đồng bộ đúng bytes UTF-8 cuối. Java cuối và CF được kiểm tiếp bằng v4 và reproduction dưới đây.
- `demo_reproduction_test.py --run-id cf-20261204-v1 --full-journey --catalog-checkout --evidence-dir out/reports/cf-20261204-reproduction`: source byte-identical, DB/index mới, JWT và ba model thật; **11 hành trình**, đủ **292 SKU checkout**, replay/stock/FR12 restart đạt. Thêm browser collaborative: RANKING ẩn danh → HYBRID demo; ảnh/đúng SKU, bật/tắt trên UI, revoke → RANKING, re-enable cold → RANKING, lượt xem hợp lệ → HYBRID, event lặp không ghi trùng, seed replay không tạo đơn hoặc đổi tồn.
- `collaborative_demo_check.py --evidence-dir out/reports/cf-20261204-live-final`: demo chính đạt JWT/HYBRID/thứ tự/ảnh/navigation; không checkout hoặc thay consent trên DB chính. Dùng `--exercise-consent` chỉ trong reproduction riêng.
- `compatibility_coverage_check.py --evidence-dir out/reports/cf-20261204-coverage-final`: **292 API**, **150/150 primary**, **576 cặp**, **15 browser samples**, mobile và ẩn khối rỗng đạt.
- `project_consistency_audit.py --evidence-dir out/reports/cf-20261204-design-complete`: **166 source / 118 native Java type / 47 bảng / 339 cột / 59 FK**, không thiếu source/operation modeled, không FQN trùng hoặc enum lệch. Native có contract và ERD consent; structural audit không thay kiểm thử hành vi.
- `python -m unittest discover -s tools/tests`: **20 test** đạt. `python tools/check-markdown-links.py` kiểm link nội bộ. Tổng hợp tại `out/reports/cf-20261204-closeout/README.md`.

DEMO dùng 24 peer giả lập có nhãn SYNTHETIC_TEST. Các kiểm thử chứng minh hành vi và điều kiện truy cập; chưa đo chất lượng gợi ý trên cộng đồng thật, NFR02 hoặc tải production. Không cần thêm container/model CF. Sau lượt chạy đã dọn đúng container/tag TEST sinh ra, giữ volume DB, model và recovery state.

Lượt chuẩn `sync-20261204-v2` đã đạt 116 unit / 125 PostgreSQL test, SQL acceptance và 9 migration hai vòng, toàn bộ browser/HTTP cùng E5 thật và fallback. `out/reports/sync-20261204-final-reproduction/` có 11 hành trình, đủ 292 SKU checkout qua ba phương thức và FR12 restart. `out/reports/sync-20261204-live-final/` kiểm 576 gợi ý E5/ảnh trên DEMO chính; `sync-20261204-live-filters/` có 106 tổ hợp filter/sort/page. `sync-20261204-design-deployed/` đối chiếu source/Word/VPP/SQL; `sync-20261204-closeout/` tổng hợp bằng chứng và giới hạn. Không dùng các số này thay cho chạy mới khi source tiếp tục thay đổi.
