# TechZone Shop

Website thiết bị công nghệ phục vụ đồ án: Java 21/Spring Boot, PostgreSQL 17/JDBC, Bootstrap 5 và kiến trúc bốn tầng.

Phạm vi: UC01 tìm kiếm keyword/hybrid E5, giọng nói Whisper, ảnh tương tự SigLIP; UC02 so sánh SKU; UC03 giỏ hàng; UC04 checkout; UC12 phụ kiện tương thích. Có kiểm tra tồn UC08, thanh toán UC09, đối soát SD09, notification FR12, xác thực Keycloak và pipeline catalog.

## Quick Start

Cần **Python 3.11**, **Docker Desktop/Engine Linux containers + Compose v2** đang chạy, Internet cho lần tải đầu. Khuyến nghị cấp Docker ít nhất khoảng 12 GiB RAM và đủ đĩa cho image/model. JDK, Maven và AI dependencies chạy trong Docker.

Windows:

Mở **Docker Desktop**, chờ Engine chạy và chọn **Linux containers**. Sau đó mở PowerShell tại thư mục gốc dự án và chạy:

```powershell
.\start.ps1
```

Nếu PowerShell chặn script: `powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1`.

Linux/macOS:

```sh
./start.sh
```

Mở **http://localhost:8080/** → **Tài khoản → Đăng nhập / Đăng ký**. Hai tài khoản local: `demo1@techzone.invalid`, `demo2@techzone.invalid`, cùng mật khẩu `DemoTechZone2026!`. Keycloak tại http://localhost:8081/; tài khoản quản trị sinh riêng trong `out/demo/settings.json`.

Launcher chuẩn bị database riêng, migration, catalog, ba model, vector index và mọi service. Không cần `.env` hay merchant/email credential. Chạy lại giữ dữ liệu đã mua và không nhân đôi seed.

Trong **Docker Desktop → Containers → `techzone-demo`**, sáu service `postgres`, `keycloak`, `text`, `voice`, `image`, `app` cần chạy. `state-init` chạy khởi tạo một lần rồi `Exited (0)` là bình thường. Launcher tự quản lý thứ tự khởi động, không cần bật từng container. Trình duyệt mở http://localhost:8080/ khi launcher báo **READY**; sau cập nhật giao diện nhấn **Ctrl + F5**.

```powershell
.\start.ps1 -Action status
.\start.ps1 -Action inbox
.\start.ps1 -Action stop
```

POSIX: `./start.sh status`, `./start.sh inbox`, `./start.sh stop`. Dừng giữ nguyên database.

## Dữ liệu và giới hạn

Toàn bộ **292 SKU** hoạt động trong môi trường `DEMO` (100% danh mục) đều được thu thập thực tế từ `thegioididong.com` (`sourceKey = TECHZONE_TGDD_V1` qua `tools/crawl_catalog.py`) trên đủ 4 danh mục (`Computer`: 75, `Smartphone`: 75, `Peripheral`: 82, `MobileAccessory`: 60). Mọi sản phẩm đều có đường dẫn nguồn `https://www.thegioididong.com/...`, đầy đủ trường thông số bắt buộc theo loại thiết bị, thuộc tính subtype, giá VND thực tế và ảnh sản phẩm chuẩn hóa JPEG (≤ 960 px) kèm biên nhận SHA-256 trong chỉ mục ảnh SigLIP; thông số thu thập tự động không tự gán xác minh kỹ thuật của hãng (`verified_at = NULL`) trừ các thông số kết nối đã được `TECHNICIAN` đối chiếu cho quy tắc tương thích `UC12`.

Keycloak và ba model AI là thật. Ba phương thức thanh toán dùng adapter local; SD09 tự đối soát, FR12 lưu inbox local. Không thu tiền hoặc gửi email Internet. Đây là cấu hình đồ án, chưa nghiệm thu production hay tải lớn. Các UC ngoài phạm vi coding chỉ được giữ ở phân tích/thiết kế.

UC12 kiểm đúng thông số đã xác minh theo loại quy tắc và chặn xung đột với toàn bộ giỏ hàng. DEMO có 576 cặp được review tài liệu, phủ **150/150 SKU máy tính và điện thoại** với 2–5 lựa chọn mỗi SKU: cáp truyền dữ liệu, thiết bị nhập liệu Bluetooth hoặc sạc điện thoại phù hợp. Phân biệt cáp dữ liệu với xuất hình/Power Delivery và sạc cơ bản với sạc nhanh tối đa. Chi tiết sản phẩm ẩn khối gợi ý khi không có phụ kiện đủ điều kiện. Xem [catalog](docs/CATALOG_GOVERNANCE.md#dữ-liệu-uc12-đã-đối-chiếu).

DEMO dùng **AI E5 để xếp hạng phụ kiện đã đủ điều kiện tương thích**. Khi AI/index lỗi, danh sách trở về thứ tự quy tắc ổn định; embedding không tạo bằng chứng tương thích. Xem [thiết kế AI](docs/AI_DESIGN.md#4-uc12-và-bằng-chứng).

## Cấu trúc và tài liệu

- `src/`: Java, giao diện Bootstrap, unit/integration test và SQL acceptance.
- `data/`: snapshot, identity, approval, quyền ảnh và dữ liệu bootstrap.
- `tools/`, `docker/`, `compose.yaml`: launcher, crawler, AI workers và công cụ kiểm thử.
- `docs/reference/`, `docs/diagrams/`: report Word, VPP, SQL và biểu đồ phân tích/thiết kế.
- `docs/evaluation/`: corpus, nhãn và license dùng cho AI/test.
- `out/`: state riêng, model cache, dependency kiểm thử, log và kết quả sinh lại; không phải source bàn giao.

[Startup](docs/STARTUP_GUIDE.md) · [Kiến trúc](docs/ARCHITECTURE.md) · [Use cases/API](docs/USE_CASES.md) · [Activity](docs/ACTIVITY_MAP.md) · [AI](docs/AI_DESIGN.md) · [Catalog/crawl](docs/CATALOG_GOVERNANCE.md) · [Thiết kế/checksum](docs/VPP_CODE_MAP.md) · [Kiểm thử](docs/TESTING.md)
