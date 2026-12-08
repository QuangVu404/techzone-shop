# Catalog, dữ liệu và thu thập

## Nguồn và phạm vi hiện hành

Pipeline: crawl (`tools/crawl_catalog.py`) → snapshot JSON (`schemaVersion: "1"`) → normalize (`CatalogImportNormalizer` v`8B2`) → preview → approval manifest → import/replay (`CatalogImportUseCase`) → import raster manifest (`LicensedCatalogImageImportService`) → refresh `TEXT`/`IMAGE` → build vector (`E5`/`SigLIP`).

Snapshot hiện hành tại `data/catalog/techzone-crawled-v1-snapshot.json` (`sourceKey = TECHZONE_TGDD_V1`) chứa **292 SKU** thu thập thực tế từ `thegioididong.com`, đạt 100% trường thông số bắt buộc và thuộc tính subtype trên cả 4 danh mục:

- `Computer` (`Laptop`: 60, `Desktop`: 15): 75 SKU (`CPU`, `RAM`, `STORAGE`, `OS`, `WEIGHT`, cùng `DISPLAY_SIZE`, `DISPLAY_RESOLUTION` cho Laptop/AIO và `GPU`, `PANEL_TYPE`, `REFRESH_RATE`, `BATTERY`, `PORTS`; hãng MacBook chuẩn hóa thành `Apple`; subtype `computerType`, `formFactor`, `workstation`).
- `Smartphone` (`Android`: 61, `iOS`: 14): 75 SKU (`SOC`, `RAM`, `STORAGE`, `DISPLAY_SIZE`, `DISPLAY_RESOLUTION`, `OS`, `BATTERY`, `CAMERA_REAR`, `CAMERA_FRONT`, `WEIGHT`, cùng `PANEL_TYPE`, `REFRESH_RATE`, `IP_RATING`; subtype `operatingSystemFamily`, `formFactor`, `biometricMethods`, `ipRating`).
- `Peripheral` (`Monitor`, `Mouse`, `Keyboard`): 82 SKU (40 màn hình đủ `DISPLAY_SIZE`, `DISPLAY_RESOLUTION`, `REFRESH_RATE`, `PANEL_TYPE`, `PORTS`, `RESPONSE_TIME`; 22 chuột và 20 bàn phím đủ `CONNECTOR`, `DPI`/`SWITCH_TYPE`; subtype `peripheralType`, `connectionTypes`).
- `MobileAccessory` (`PowerBank`, `Charger`, `Cable`): 60 SKU (22 pin dự phòng, 20 củ sạc nhanh, 18 cáp sạc/dữ liệu đủ `MODEL`, `CONNECTOR`, `BATTERY`/`POWER_DELIVERY`; subtype `accessoryType`, `materials`).

Catalog `DEMO` chứa **100% sản phẩm từ `thegioididong.com`** (**292 SKU hoạt động**, không pha trộn sản phẩm giả lập hay dữ liệu ngoài TGDD). Toàn bộ 292 SKU hiển thị đều có `sourceUrl` trỏ trực tiếp tới trang sản phẩm gốc trên `thegioididong.com` và có ảnh sản phẩm raster riêng đã kiểm mã băm SHA-256 (292 asset ảnh độc nhất trong `data/demo/crawled-images/`).

## Công cụ thu thập và chuẩn bị ảnh

- [crawl_catalog.py](../tools/crawl_catalog.py) thu thập dữ liệu JSON-LD (`Product` / `ProductGroup`) và ảnh sản phẩm từ `thegioididong.com`, lọc nghiêm ngặt các mặt hàng đủ 100% trường bắt buộc theo danh mục, quy đổi `RAM`/`STORAGE` về `GB` thập phân, `WEIGHT` về `G`, chuẩn hóa ảnh về JPEG RGB ≤ 960 px và ghi biên nhận SHA-256 kèm `sourceUrl`/`collectedAt` vào `data/demo/crawled-images/`.
- [acquire_catalog.py](../tools/image/acquire_catalog.py) hỗ trợ tải lại hoặc đóng gói manifest ảnh tham chiếu `SOURCE-REFERENCE` (`reviewedBy = AUTO_WEB_IMAGE_IMPORT`, `purpose = SYNTHETIC_TEST`, chỉ cho phép trong môi trường `DEMO`).
- [prepare_corpus.py](../tools/image/prepare_corpus.py) quản lý bộ dữ liệu đánh giá độc lập `COMMONS_PRODUCT_PHOTOS_V1` từ Wikimedia Commons dùng cho hiệu chuẩn và đo kiểm `SD11`.

## Bootstrap, preview, import và commercial gate

`tools/startup/demo_catalog.py` khởi tạo catalog `DEMO` có đối chiếu chữ ký SHA-256 (`out/demo/demo-catalog.json`): nạp tài khoản/giỏ hàng mẫu (`business-seed.sql`), chạy `preview` → `import` → `import` (kiểm chứng replay idempotent) duy nhất cho nguồn `TECHZONE_TGDD_V1`, khởi tạo tồn kho `DEMO-LOCAL` (50 đơn vị/SKU), ghi nhận đối chiếu kỹ thuật của `TECHNICIAN` và quy tắc tương thích thực tế giữa các thiết bị TGDD (`MacBook Air M5` ↔ `Logitech MX Master 4` / `Cáp Type-C 100W Xmobile`, `iPhone 15` ↔ `Sạc nhanh Apple MGTU4`), nạp manifest ảnh `crawled-image-manifest.json` rồi `refresh-index`. Các lần chạy `start` tiếp theo giữ nguyên giỏ hàng, đơn hàng và tồn kho đã tiêu thụ.

Batch import bất biến theo `(source_key, content_hash, normalization_version)`. `CatalogImportRepository` đồng bộ trực tiếp các thuộc tính subtype (`computer`, `smartphone`, `peripheral`, `mobile_accessory`) từ `sourceMetadata` ngay trong giao dịch import. Hàm SQL `catalog_variant_commercially_allowed` đảm bảo mọi biến thể có `catalog_variant_provenance` đều bắt buộc phải có quyết định trong `catalog_commercial_decision`: `SYNTHETIC_TEST` chỉ hiển thị khi cả Spring profile và `catalog_environment` là `TEST`/`DEMO`; môi trường `PRODUCTION` bắt buộc quyết định `APPROVED` từ `SALES_STAFF` hoặc `STORE_MANAGER`.

CLI quản trị trên stack đang chạy:

```sh
python tools/primary.py catalog --command preview --property techzone.catalog.source-key=TECHZONE_TGDD_V1 --property techzone.catalog.source-location=file:/catalog/source/techzone-crawled-v1-snapshot.json
python tools/primary.py catalog --command import --property techzone.catalog.source-key=TECHZONE_TGDD_V1 --property techzone.catalog.source-location=file:/catalog/source/techzone-crawled-v1-snapshot.json --property techzone.catalog.approval-location=file:/catalog/demo/techzone-crawled-v1-approval.json
python tools/primary.py catalog --command refresh-index
```

## Xác minh kỹ thuật và kiểm chứng

`collected_at` là thời điểm thu thập nguồn; mọi thông số từ `TECHZONE_TGDD_V1` và `TECHZONE_FIXTURE_V1` luôn được nạp với `verified_at = NULL` và chỉ được coi là xác minh kỹ thuật khi có bản ghi đối chiếu của `TECHNICIAN` trong `technical_spec_verification`. Bảng chi tiết và so sánh chỉ hiển thị giá trị/đơn vị, “Chưa rõ” khi thiếu dữ liệu. Không hiển thị các nhãn xác minh, nguồn lặp theo từng thông số hoặc mục nguồn/thời gian thu thập trong chi tiết; provenance và cờ `verified` vẫn được lưu và trả qua API để kiểm tra UC12. Ghi công theo giấy phép ảnh/dữ liệu vẫn được giữ khi áp dụng.

[remediate-techapi-verification.sql](../tools/remediate-techapi-verification.sql) là script phục hồi có kiểm soát (được kiểm thử tự động trong `CatalogImportPipelineIT`): chỉ xóa `verified_at` khi có bản ghi `catalog_verified_at_correction` hợp lệ và chưa có attestation kỹ thuật.

Các công cụ kiểm tra độ đầy đủ của catalog trên stack thật: `tools/catalog_information_check.py`, `tools/catalog_specification_check.py` và `tools/catalog_specification_browser_check.py` (ghi bằng chứng vào thư mục mới dưới `out/reports/`).

## Dữ liệu UC12 đã đối chiếu

`data/demo/compatibility-review-v1.json` giữ nguyên 13 thông số và 6 cặp review ban đầu. `compatibility-review-v2.json` bổ sung 346 fact được đối chiếu và 557 cặp cụ thể; tổng **563 cặp, phủ 150/150 SKU Computer/Smartphone**, mỗi SKU có 2–5 phụ kiện. Chỉ áp trong DEMO với tài khoản TECHNICIAN đang hoạt động; đây là review tài liệu, không phải chứng nhận kiểm tra phần cứng thực tế hoặc phê duyệt production. Nguồn gốc v1: [Apple MacBook Air M5](https://support.apple.com/en-us/126320), [iPhone 15](https://support.apple.com/en-us/111831), [Logitech MX Master 4](https://www.logitech.com/en-us/products/mice/mx-master-4.html), [Apple MGTU4](https://www.apple.com/vn/shop/product/mgtu4za/a/40w-dynamic-power-adapter-with-60w-max), [cáp Xmobile DS1706C](https://www.thegioididong.com/cap-dien-thoai/cap-type-c-type-c-1m-100w-xmobile-ds1706c).

V2 lưu định danh, URL cuối, SHA-256 và các trường quan sát từ 155 trang công bố đọc lại, cùng phạm vi đối chiếu từng cặp. Kết hợp thông tin cổng/Bluetooth từng SKU với tài liệu [USB-IF](https://www.usb.org/sites/default/files/usb_type-c_language_product_and_packaging_guidelines_20230320.pdf), [Intel Thunderbolt/USB-C](https://www.intel.com/content/www/us/en/architecture-and-technology/thunderbolt/thunderbolt-4-vs-usb-c.html), [Logitech K380s](https://support.logi.com/hc/en-001/articles/16170851777047-Getting-Started-Pebble-Keys-2-K380s), [Samsung EP-T2510](https://www.samsung.com/uk/mobile-accessories/25w-power-adapter-black-ep-t2510nbeggb/) và bảng đầu vào/đầu ra của hai cáp Xmobile. Chỉ gán các khả năng đã đối chiếu; không đổi trạng thái toàn bộ thông số crawl. Cổng Type-C chỉ truyền dữ liệu không được xem là Power Delivery; sạc Samsung 5 V cơ bản không đồng nghĩa sạc nhanh tối đa của OPPO/Xiaomi/vivo.

Launcher áp mỗi phiên bản review trong một transaction, kiểm giá trị/đơn vị/nguồn live khớp manifest; fact mới còn phải khớp guard thông số gốc dưới khóa variant. Giữ snapshot crawl và timestamp đã xác minh hiện có, không tự sửa CONNECTOR lỗi thu thập thành dữ liệu đã xác minh. Hai journal `out/demo/compatibility-review.json` và `compatibility-review-v2.json` độc lập seed catalog; DB hiện hữu giữ v1 rồi áp bổ sung v2, không đặt lại tồn/giỏ/đơn hoặc nới quy tắc từ chối. Review thay đổi cần phiên bản/migration được đối chiếu rõ ràng. Trường hợp không có cặp phù hợp trong 142 SKU màn hình/phụ kiện còn lại trả rỗng và ẩn khối rỗng ở chi tiết.

Ngoại lệ thu hồi được khai báo chính xác trong `revocations`: CONNECTOR của MGTU4 chứa tên sản phẩm đã được seed cũ đánh dấu xác minh sai. Chỉ thu hồi khi SKU/key/value/unit/source và biên bản của `demo-tech-reviewer` khớp; lưu đầy đủ timestamp và biên bản trước đó vào `catalog_verified_at_correction` rồi xóa nhãn xác minh. Không đổi giá trị crawl hoặc dịch timestamp lịch sử.

Collaborative không thay catalog 292 SKU hoặc review kỹ thuật. `data/demo/collaborative-demo-v1.json` chỉ mô phỏng hành vi, purpose SYNTHETIC_TEST, SHA-256 ghim trong application-demo.yml. LIVE loại peer và event fixture của profile mô phỏng; production không mở cohort DEMO. Journal riêng `out/demo/collaborative-demo-v1.json` ngăn seed lại consent/history, giữ nguyên đơn/giỏ/tồn.
