# TechZone Shop

Website thiết bị công nghệ phục vụ đồ án: Java 21/Spring Boot, PostgreSQL 17/JDBC, Bootstrap 5 và kiến trúc bốn tầng.

Phạm vi: UC01 tìm kiếm keyword/hybrid E5, giọng nói Whisper, ảnh tương tự SigLIP; UC02 so sánh SKU; UC03 giỏ hàng; UC04 checkout; UC12 phụ kiện tương thích. Có kiểm tra tồn UC08, thanh toán UC09, đối soát SD09, notification FR12, xác thực Keycloak và pipeline catalog.

## Quick Start

Cần **Python 3.11**, **Docker Desktop/Engine Linux containers + Compose v2** đang chạy, Internet cho lần tải đầu. Khuyến nghị cấp Docker ít nhất khoảng 12 GiB RAM và đủ đĩa cho image/model. JDK, Maven và AI dependencies chạy trong Docker.

Windows:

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

```powershell
.\start.ps1 -Action status
.\start.ps1 -Action inbox
.\start.ps1 -Action stop
```

POSIX: `./start.sh status`, `./start.sh inbox`, `./start.sh stop`. Dừng giữ nguyên database.

## Dữ liệu và giới hạn

214 SKU hoạt động, có bộ thông số theo loại sản phẩm. Dữ liệu gồm quan sát nguồn và cấu hình TechZone cho trình diễn; không phải mọi giá trị đều được hãng xác nhận. 202 record nguồn vẫn REVIEW. Có 11 ảnh có quyền cho 9 Product/14 SKU; 200 SKU dùng hình minh họa.

Keycloak và ba model AI là thật. Ba phương thức thanh toán dùng adapter local; SD09 tự đối soát, FR12 lưu inbox local. Không thu tiền hoặc gửi email Internet. Đây là cấu hình đồ án, chưa nghiệm thu production hay tải lớn. Các UC ngoài phạm vi coding chỉ được giữ ở phân tích/thiết kế.

## Cấu trúc và tài liệu

- `src/`: Java, giao diện Bootstrap, unit/integration test và SQL acceptance.
- `data/`: snapshot, identity, approval, quyền ảnh và dữ liệu bootstrap.
- `tools/`, `docker/`, `compose.yaml`: launcher, crawler, AI workers và công cụ kiểm thử.
- `docs/reference/`, `docs/diagrams/`: report Word, VPP, SQL và biểu đồ phân tích/thiết kế.
- `docs/evaluation/`: corpus, nhãn và license dùng cho AI/test.
- `out/`: state riêng, model cache, dependency kiểm thử, log và kết quả sinh lại; không phải source bàn giao.

[Startup](docs/STARTUP_GUIDE.md) · [Kiến trúc](docs/ARCHITECTURE.md) · [Use cases/API](docs/USE_CASES.md) · [Activity](docs/ACTIVITY_MAP.md) · [AI](docs/AI_DESIGN.md) · [Catalog/crawl](docs/CATALOG_GOVERNANCE.md) · [Thiết kế/checksum](docs/VPP_CODE_MAP.md) · [Kiểm thử](docs/TESTING.md)
