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

## Kết quả hiện hành

Kết quả mới sinh ở `out/reports/`, build/cache/state ở `out/`. Các báo cáo theo giai đoạn đã loại theo yêu cầu dọn dự án; corpus/labels/license/testscript và phân tích chính vẫn giữ. Chỉ trích số đo từ lượt chạy thực tế, không suy chất lượng production từ fixture/corpusnhỏ hoặc workloadlocal. Xem summary JSON/log của mỗi run để phân biệt unit, PG, browser và HTTP; không cộng sốcase khác loại thành một chỉ số chất lượng.

Kiểm chứng mới sau khi thay toàn bộ dữ liệu catalog sang nguồn crawl `TECHZONE_TGDD_V1` ngày 03/12/2026:

| Kiểm tra | Kết quả |
| --- | --- |
| Maven clean verify / PostgreSQL verify | 102 unit / 120 PG; 0 failure/error/skip |
| SQL acceptance / migration | Đạt trên DB riêng; năm migration chạy hai vòng idempotent |
| Catalog completeness & filter sweep | 292/292 SKU hoạt động (100% từ `thegioididong.com`) đủ 100% trường thông số bắt buộc, subtype và 292/292 SKU có ảnh raster; 106 tổ hợp filter/sort/page khớp tuyệt đối |
| Browser E2E acceptance (`demo_acceptance.py`) | 9/9 hành trình đạt (Keycloak PKCE/JWT, UC01 Hybrid E5, SD10 Whisper, SD11 SigLIP, UC02 compare, UC03/UC08/UC12 cart & compatibility, UC04/SD09/FR12 checkout 3 phương thức & replay, responsive) |
| Python tooling | 12 unit test đạt (`test_crawl_catalog`, `test_demo_catalog`, `test_main_regression`) |
| Thiết kế / source / link | 115 type VPP / 163 Java, 46 bảng / 333 cột / 58 FK; 0 missing modeled source / operation; 175 link nội bộ hợp lệ |

Output kiểm chứng hiện hành: `out/reports/regression/crawled-v1-pass/`, `out/reports/tgdd-only-spec-check-v1/`, `out/reports/tgdd-only-info-check-v1/`, `out/reports/tgdd-only-spec-browser-v1/`, `out/reports/crawled-design-audit-v1/`, `out/reports/tgdd-only-demo-acceptance-v1/`.

Khi hoàn tất kiểm tra, dừng/xóa đúng container và image build tạm đã xác minh ownership; không xóa volume database hoặc private recovery state và không global prune. Các tag `techzone-main-*:local` là năm image chạy của Compose hiện hành, không phải năm phiên bản dự án khác nhau. Không coi trạng thái “reclaimable” của Docker là bằng chứng tài nguyên thuộc TechZone hoặc được phép xóa dữ liệu.

Sau bộ regression trên, sửa hai nhãn OIDC đã mất dấu thành `?` ngay trong HTML. Kiểm chứng mới ở `out/reports/auth-text-current/`: tái hiện lỗi trước sửa, rà cả nội dung ẩn và bốn kiểm tra desktop/mobile với đăng nhập/đăng xuất Keycloak thật, không sửa giỏ hoặc tạo đơn. Các browser harness hiện hữu đã bổ sung assertion chính xác cho hai nhãn. Lượt sửa nội dung này kiểm tra bằng browser; không dùng số đếm Maven/PostgreSQL trước đó để mô tả một lượt chạy mới sau sửa nhãn.

Ngày 04/12/2026, bỏ nhãn “Có thông tin”, nguồn lặp trong bảng chi tiết/so sánh và mục nguồn/thời gian thu thập ở chi tiết. Kiểm chứng mới tại `out/reports/spec-ui-cleanup-20261204-final/` (8 loại thiết bị, so sánh, mobile, ảnh chụp riêng bảng thông số), `out/reports/spec-ui-cleanup-20261204/verification.json` (giữ đúng nhãn đã xác minh và không thêm nhãn khi thiếu dữ liệu) và `out/reports/catalog-ui-cleanup-20261204/` (292 SKU/292 ảnh, bốn nhóm kiểm tra browser). Không có lỗi JavaScript trong hai lượt browser; chỉ đọc catalog, không checkout. Thay đổi hiển thị này không chạy lại Maven/PostgreSQL regression.

UC12 hiện hành: `out/reports/regression/uc12-coverage-v1/junit-summary.json` ghi 112 unit test và 123 PostgreSQL integration test, không failure/error/skip; SQL acceptance và bảy migration chạy hai vòng trên DB riêng. Các ca kiểm bằng chứng theo rule type, unit/công suất, model fit, thiếu/giả/khóa trùng, rule từ chối và xung đột với món khác trong giỏ, recheck sau ranking và lỗi metadata ranker. Bộ browser/HTTP cùng thư mục chạy đầy đủ A01–A13/FPA; năm ca UC12 gồm double click, cart-wide deny, phản hồi cũ, giỏ khóa và ẩn/hiện lại khối rỗng. Ca mới phân biệt cáp dữ liệu với PD/xuất hình, sạc 5 V cơ bản với sạc nhanh tối đa và không áp chính sách sạc điện thoại cho laptop.

`out/reports/uc12-coverage-reproduction/` nghiệm thu source sạch + DB mới: 10 hành trình, đủ 292 SKU/292 lượt kiểm gợi ý; **150/150 máy tính/điện thoại có 2–5 phụ kiện, tổng 576 cặp đúng manifest**. Kiểm cả ba phương thức checkout, SD09/FR12 và restart không gửi trùng. Review v1/v2 áp lại không đổi dữ liệu; trường CONNECTOR lỗi có audit thu hồi. `out/reports/uc12-coverage-design/` kiểm Java/VPP/SQL/Word, giữ 46 bảng/333 cột/58 FK; `out/reports/uc12-coverage-deployment/` ghi cập nhật app READY cùng số đơn/thanh toán/giỏ/tồn trước và sau. Python tooling: 16 test đạt. Các checkout nghiệm thu chạy trên DB mới, không mua vào DB đang sử dụng.

Để kiểm độ phủ API và giao diện trên DEMO đang chạy mà không sửa giỏ/checkout: `out/browser-test-venv/Scripts/python.exe tools/compatibility_coverage_check.py --evidence-dir out/reports/uc12-coverage-live`. Chọn thư mục mới mỗi lượt. Công cụ kiểm tất cả 292 SKU, so sánh chính xác tập phụ kiện với review, bắt buộc 75 Computer + 75 Smartphone đều có gợi ý, rồi kiểm từng hãng trên desktop/mobile và khối rỗng được ẩn. Evidence live hiện hành tại `out/reports/uc12-coverage-live/`.
