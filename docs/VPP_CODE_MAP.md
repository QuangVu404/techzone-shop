# Ánh xạ phân tích, VPP, Java và PostgreSQL

## Nguồn chuẩn

- [Report Word](reference/TechZone_Report.docx): phân tích yêu cầu, Class Analysis, thiết kế nghiệp vụ/AI, Activity/Sequence, triển khai hiện hành.
- [VPP](reference/vpp/TechZone_Design_ORM.vpp): mô hình chỉnh sửa được, không phải source Java để ghi đè.
- [SQL PostgreSQL](reference/TechZone_PostgreSQL.sql), [migrations](migrations/): schema thực; CHECK/function/trigger/index lấy SQL làm chuẩn.
- [Java](../src/main/java/), [Architecture](ARCHITECTURE.md), [Use cases](USE_CASES.md): implementation và hợp đồng chi tiết.

Class Analysis 24 khái niệm, Class Design 36 ORM, native 115 type Java / 13 enum / 58 literal và implementation 163 file production là các mức khác nhau. 48 helper viết tay không phải tất cả được formal model; future-use-case stubs ngoài coding được giữ. Không tuyên bố mọi chữ ký/nhánh đã được chứng minh bằng kiểm đếm tên.

ERD nghiệp vụ33bảng/45FK +catalog12bảng/12FK +confirmation outbox1bảng/1FK =46bảng/333cột/58FK. Mô hình ORM là ánh xạ thiết kế; runtime dùng JDBC, không Hibernate/JPA. Joined inheritance Product/User; sharedPK/subtype và payment discriminator đối chiếu SQL.

## Truy vết

| Nội dung | Biểu đồ/implementation |
| --- | --- |
| Actor/phạm vi | [Use cases](diagrams/Fig-04-Use-Cases.png), [Activity map](ACTIVITY_MAP.md) |
| Class Analysis/Design | [Analysis](diagrams/Fig-10-Class-Analysis.png), [Design](diagrams/Fig-11-Class-Design.png) |
| Identity/shipping/payment | [Identity](diagrams/Fig-11A-Identity-and-Shipping.png), [Payment](diagrams/Fig-11B-Payment-Methods.png) |
| Tầng/package | [Layers](diagrams/Fig-13-Layered-Architecture.png), [Contracts](diagrams/Fig-23-Implementation-Contracts.png) |
| ERD | [Domain](diagrams/Fig-12-PostgreSQL-ERD.png), các supplement catalog/outbox trong VPP |
| Search | SearchController → SearchUseCase → CatalogSearchReader/repository/VectorIndex; [hybrid](diagrams/UC01-Hybrid-Sequence.mmd) |
| Media | [SD10](diagrams/Fig-22B-SD10-Voice-Search.png), [SD11](diagrams/Fig-22C-SD11-Image-Search.png); SpeechRecognizer/ImageEncoder/ImageVectorIndex |
| Checkout/SD09/FR12 | CheckoutUseCase, OrderRepository, UtcJdbc, ProductJdbcMapper, CheckoutReconciliationJob, NotificationDispatchUseCase/Repository/Gateway |
| Frontend | Bootstrap static modules, CatalogDisplayReader/Repository và StorefrontController |
| Local provider | [Sequence](diagrams/Demo-Local-Sequence.mmd), DemoPaymentGateway/DemoNotificationGateway; production provider class giữ riêng theoprofile |

SD01 gốc đọc cùng Hybrid supplement; SD03/SD04/SD09 đọc cùng các supplement recovery/FPA/localprovider hiện hành. Helper enrichment là tooling pinned, không thêm class/domain/schema. Các ảnh `docs/diagrams/` là thành phần phân tích/thiết kế, không xóa chỉ vì có tên prompt/mốc xuất.

## Xuất lại Java

Cần Visual Paradigm cài local, Python3.11. Xuất vào thư mục review mới, tuyệt đối không `src/main/java`:

```powershell
python tools/TechZone_Generate_Java.py --vp "C:\Program Files\Visual Paradigm 18.1" --project docs/reference/vpp/TechZone_Design_ORM.vpp --out out/review-export
```

Script dùng stocktemplates của VP trong thư mục tạm và sửa rendering enum tại đó; không cần bản template copy trongrepo. Kiểm path/package/file/enum với native model. Dùng output mới; chỉ `--overwrite` khi chủ động thay file review. Trong GUI: Tools → Code → Instant Generator → Java → package techzone, không packageanalysis; output review mới, bỏ Ant build. Kiểm đủ CARD/BANK_TRANSFER/E_WALLET; so diff với implementation, không copy đè logic.

`TechZone_Rebuild_ERD.py` dựng view nghiệp vụ trong bản sao VPP; `TechZone_Catalog_ERD.py` kiểm/cập nhật catalog view từ schema thực. Không dùng DDL reverse củaVP thay canonicalSQL. Để lấy schema thực và kiểm model: `python tools/project_consistency_audit.py --evidence-dir out/reports/design-check` (DBdemo đang chạy, python-docx). Lệnh chỉ đọc và tạo physical-schema.json, inventory, checksum; sau đó có thể dùng manifest mới với `TechZone_Catalog_ERD.py --schema <path> --project <vpp>`.

## Checksum canonical

SHA-256 được cập nhật cùng nội dung hiện hành; công cụ consistency cũng sinh checksum source/design cho mỗi lần chạy. Không phải bằng chứng thay thế kiểm thử hành vi.

| Artifact | SHA-256 |
| --- | --- |
| `TechZone_Report.docx` | `54cb02085b7a09d958f96c398c4a3255442b8c8a76465e4462a0a7b872919396` |
| `TechZone_Design_ORM.vpp` | `f3fb539386c63bd081b716e1e2d09f51c07bf98100809c53682362b9b2e33d03` |
| `TechZone_PostgreSQL.sql` | `2abfb7d2f9cfac7be8e97d246fb6d70f36c7a1c6112e9592f159d9e644e27fd4` |
