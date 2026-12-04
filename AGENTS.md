# Hướng dẫn làm việc với TechZone

Chỉ một source tại gốc repo, một Compose mặc định `techzone-demo`, điều phối bởi `tools/primary.py`. Cấu hình hiện hành là đồ án local: PostgreSQL DEMO riêng, Keycloak/JWT thật, E5/Whisper/SigLIP pretrained thật, DemoPaymentGateway và DemoNotificationGateway local. Không yêu cầu provider production và không tự mở rộng nghiệp vụ.

Đọc [README](README.md), [startup](docs/STARTUP_GUIDE.md), [kiến trúc](docs/ARCHITECTURE.md), [use cases](docs/USE_CASES.md), [AI](docs/AI_DESIGN.md), [catalog](docs/CATALOG_GOVERNANCE.md) và [thiết kế](docs/VPP_CODE_MAP.md) trước khi đổi phần liên quan. Report chính tại `docs/reference/TechZone_Report.docx`; VPP tại `docs/reference/vpp/TechZone_Design_ORM.vpp`; SQL chuẩn tại `docs/reference/TechZone_PostgreSQL.sql`.

## Phạm vi và bất biến

- Coding UC01/02/03/04/12, cùng UC08/09/SD09, catalog/FR12/auth/UI hỗ trợ. Giữ class/stub ngoài scope phục vụ thiết kế; không coi chúng là chức năng đã triển khai.
- Presentation lấy principal đã xác thực; Application điều phối use case/transaction; Domain giữ bất biến; Infrastructure xử lý JDBC/port-adapter. Không đưa nghiệp vụ vào Bootstrap JavaScript.
- Tìm lớp/phương thức hiện có trước khi tạo contract. `src/main/java/techzone/` bắt nguồn VPP; bootstrap ngoài cây này. Không sinh skeleton đè implementation. Người dùng có thể tái sinh đầy đủ bằng Instant Generator GUI với cấu hình implementation đã lưu trong VPP. Tự động ghi vào `src/main/java` dùng `TechZone_Generate_Java.py --mode implementation` sau kiểm structure/hash/javac, giữ journal và rollback khi ghi lỗi. Mỗi FQN chỉ một source. Khi đổi Java, cập nhật implementation bundle trong VPP bằng inventory javac sau kiểm thử, rồi chạy `TechZone_Configure_Instant_Generator.py` để đồng bộ cấu hình GUI/biểu diễn tham số generic tránh lỗi VP18.1; không tự lấy Java hiện có để bù file thiếu khi tái sinh.
- Tiền BigDecimal, thời gian Instant, JDBC timestamp dùng UtcJdbc. Không dịch timestamp lịch sử thiếu bằng chứng. ID qua TechZoneDatabase.nextId; shared PK dùng ID cha.
- Checkout kiểm replay key/fingerprint trước điều kiện giỏ mới. Commit order/attempt/shipping/reservation/khóa giỏ trước gateway. Sau đủ khóa phải lấy lại thời gian và kiểm deadline; late payment không CONFIRMED. Giữ ownership, rollback, concurrency và idempotency.
- SD09 bounded batch/per-order isolation/advisory lock. FR12 outbox atomic với CONFIRMED; gửi sau commit, key cố định, retry lỗi tạm thời; INVALID_RECIPIENT terminal, không tự đổi recipient lịch sử.
- Compatibility có bất kỳ rule từ chối thì chặn cả UC08/UC12. Không suy compatibility hoặc verification từ embedding, ảnh, dữ liệu cấu hình hoặc upstream verified flag.
- UC01 candidate → live catalog → active/commercial gate và mọi hard filter → exact SKU/RRF/stable page. Capped pool total=null. Non-relevance và fallback giữ keyword. Không giữ DB transaction qua encoder/gateway.
- ASR chỉ trả transcript để sửa/xác nhận, rồi dùng GET UC01. Image chỉ dùng raster đã kiểm SHA-256 trong chỉ mục riêng (`SOURCE-REFERENCE` cho môi trường DEMO hoặc CC/owned đã duyệt), lỗi index/encoder 503 khác no-match 200. Dọn query temp, không lưu/log raw media.
- UI text-safe, same-origin API, cart mutation queue/identity guard; giữ key+payload khi retry checkout, không tự tính trạng thái thanh toán hoặc đặt badge giỏ theo order cũ.

## Dữ liệu và vận hành

Giữ snapshot/approval/identity/provenance và commercial gate (`SYNTHETIC_TEST` chỉ mở trong TEST/DEMO; production đòi `APPROVED`). 100% sản phẩm trong môi trường DEMO được thu thập thực tế từ `thegioididong.com` (`sourceKey = TECHZONE_TGDD_V1` qua `tools/crawl_catalog.py`), gồm **292 SKU** hoạt động thuộc đủ 4 danh mục (`Computer`: 75, `Smartphone`: 75, `Peripheral`: 82, `MobileAccessory`: 60) kèm 292 ảnh raster chuẩn hóa JPEG. Mọi SKU đều đủ 100% thông số bắt buộc và thuộc tính subtype; thông số thu thập tự động giữ trạng thái unverified (`verified_at = NULL`), tách biệt với các thông số được `TECHNICIAN` đối chiếu xác minh cho quy tắc tương thích (`UC12`).

Không xóa `out/demo`, `out/models`, volume DB hoặc private recovery state khi dọn artifact thường ngày. Không global Docker prune, không chạm dữ liệu development/production. Chỉ quản lý container có ownership đúng. Không in secret trong settings/runtime.env. Không tạo ZIP hoặc source thứ hai nếu không được yêu cầu.

Khi dọn file, giữ toàn bộ code phục vụ sinh mã từ Visual Paradigm: các script `TechZone_*`, `JavaContractInventory.java`, `tools/codegen/`, `tools/vp-templates/`, test liên quan và VPP chuẩn. Không coi template VP cũ là artifact để tự xóa.

Tài liệu hiện hành được gộp theo chủ đề; không tái tạo báo cáo giai đoạn. Kết quả kiểm thử sinh ở `out/reports/`, không dùng kết quả cũ thay chạy mới. Khi đổi contract, đồng bộ tài liệu/VPP/SQL và browser regression tương ứng.

## Kiểm chứng

Theo [TESTING](docs/TESTING.md): `mvn clean verify`, `mvn -Ppostgres-it verify`, SQL acceptance trên DB riêng; driver `tools/main_regression.py` chạy Maven/PG/browser/HTTP. Công cụ `demo_reproduction_test.py` nghiệm thu source sạch + DB mới, không mua vào database đang sử dụng. Giữ regression A01–A13 và FPA-01–07. Chỉ kết luận đạt khi đã chạy và có assertion/bằng chứng.
