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

Harness tạo source tạm byte-identical, DB/index mới và namespace riêng, dùng cachemodels có sẵn; tự dọn source tạm sau khi dừngcontainer. Không phải phiên bảnsource thứ hai để phát triển. Ports18084/18085 phải rảnh. Kiểm214SKU keyword/hybrid/compare/cart/filter, voice/image thật, auth, checkout3method, SD09/outbox/inbox, restart và không gửi trùng. `--catalog-checkout` mua198SKU nguồn trên DBtạm, không tác động tồn demođang dùng. Browser loop giữ frozencheckout/idempotency theoUI; khi tạo đơn khác phải bắt đầu yêu cầu mới.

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

Kiểm chứng mới sau khi dọn file và Docker ngày 03/12/2026:

| Kiểm tra | Kết quả |
| --- | --- |
| Maven clean verify / PostgreSQL verify | 102 unit / 117 PG; 0 failure/error/skip |
| SQL acceptance / migration | Đạt trên DB riêng; bốn migration chạy hai vòng |
| Browser / HTTP | 30 nhóm / 21 kiểm tra đạt |
| Python tooling | 22 test đạt |
| AI worker unit tests | Text cache3 / audio8 / image7, chạy trong image hiện hành, đều đạt |
| Source sạch, DB/index mới, ba model thật | 11 nhóm hành trình đạt; 214 SKU; checkout198SKU nguồn/3method |
| SD09 / FR12 sau restart | 6 đơn CONFIRMED, 6 attempt và6notification SENT; không lặp |
| Launcher và AI recovery | 3 nhóm: chạy lặp, stop/start, AI outage/fallback/phục hồi; số liệu nghiệp vụ giữ nguyên |
| Thiết kế / source / link | 115 type VPP/164Java,46bảng/58FK; không thiếu modeledsource; 180linknội bộ hợp lệ |

Output hiện hành: `out/reports/regression/prune-current/`, `out/reports/reproduction-current/`, `out/reports/design-current/`, `out/reports/lifecycle-current/`, `out/reports/worker-*.log`. Đây là lượt chạy mới; báo cáo giai đoạn và output cũ đã được xóa. Source sạch chạy với PostgreSQL/index mới, còn database đang sử dụng không bị reset.

Khi hoàn tất kiểm tra, dừng/xóa đúng container và image build tạm đã xác minh ownership; không xóa volume database hoặc private recovery state và không global prune. Các tag `techzone-main-*:local` là năm image chạy của Compose hiện hành, không phải năm phiên bản dự án khác nhau. Không coi trạng thái “reclaimable” của Docker là bằng chứng tài nguyên thuộc TechZone hoặc được phép xóa dữ liệu.

Sau bộ regression trên, sửa hai nhãn OIDC đã mất dấu thành `?` ngay trong HTML. Kiểm chứng mới ở `out/reports/auth-text-current/`: tái hiện lỗi trước sửa, rà cả nội dung ẩn và bốn kiểm tra desktop/mobile với đăng nhập/đăng xuất Keycloak thật, không sửa giỏ hoặc tạo đơn. Các browser harness hiện hữu đã bổ sung assertion chính xác cho hai nhãn. Lượt sửa nội dung này kiểm tra bằng browser; không dùng số đếm Maven/PostgreSQL trước đó để mô tả một lượt chạy mới sau sửa nhãn.
