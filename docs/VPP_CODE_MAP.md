# Ánh xạ phân tích, VPP, Java và PostgreSQL

## Nguồn chuẩn

- [Report Word](reference/TechZone_Report.docx): phân tích yêu cầu, Class Analysis, thiết kế nghiệp vụ/AI, Activity/Sequence, triển khai hiện hành.
- [VPP](reference/vpp/TechZone_Design_ORM.vpp): mô hình UML chỉnh sửa được kèm bundle implementation đầy đủ để tái sinh Java bằng Instant Generator.
- [SQL PostgreSQL](reference/TechZone_PostgreSQL.sql), [migrations](migrations/): schema thực; CHECK/function/trigger/index lấy SQL làm chuẩn.
- [Java](../src/main/java/), [Architecture](ARCHITECTURE.md), [Use cases](USE_CASES.md): implementation và hợp đồng chi tiết.

Class Analysis 24 khái niệm, Class Design 37 ORM và Java implementation là các mức khác nhau. VPP hiện lưu **167 compilation unit / 271 type Java có tên (167 top-level + 104 nested)**, gồm 13 enum top-level/59 literal (đã bổ sung `CodPayment` và `PaymentMethod.COD`). Hai bootstrap vẫn ở `com.techzone.bootstrap`, ngoài cây `techzone`. Các helper cũng có classifier và implementation trong VPP. Class/stub ngoài coding scope được giữ đúng trạng thái, không coi là nghiệp vụ đã triển khai.

Bundle triển khai lưu toàn bộ compilation unit trên classifier bằng tagged value `techzone.java.unit`, gồm import, annotation, constructor, field initialization, thân hàm, record, lớp lồng và các nhánh Java21. Đây là lưu mã triển khai rõ ràng trong model để round-trip; sơ đồ lớp không tự suy ra được logic nghiệp vụ. `PROJECT_FILE` trong VPP giữ manifest và template có checksum; không đọc Java hiện có để bù khi sinh lại.

ERD nghiệp vụ33bảng/45FK +catalog12bảng/12FK +confirmation outbox1bảng/1FK =46bảng/333cột/58FK; personalization_profile + event_key → 47 bảng/339 cột/59 FK. Mô hình ORM là ánh xạ thiết kế; runtime dùng JDBC, không Hibernate/JPA. Joined inheritance Product/User; sharedPK/subtype và payment discriminator đối chiếu SQL.

## Truy vết

| Nội dung | Biểu đồ/implementation |
| --- | --- |
| Actor/phạm vi | [Use cases](diagrams/Fig-04-Use-Cases.png), [Activity map](ACTIVITY_MAP.md) |
| Class Analysis/Design | [Analysis](diagrams/Fig-10-Class-Analysis.png), [Design](diagrams/Fig-11-Class-Design.png) |
| Identity/shipping/payment | [Identity](diagrams/Fig-11A-Identity-and-Shipping.png), [Payment](diagrams/Fig-11B-Payment-Methods.png) |
| Tầng/package | [Layers](diagrams/Fig-13-Layered-Architecture.png), [Contracts](diagrams/Fig-23-Implementation-Contracts.png) |
| ERD | [Domain](diagrams/Fig-12-PostgreSQL-ERD.png), các supplement catalog/outbox trong VPP |
| Search | SearchController → SearchUseCase → CatalogSearchReader/repository/VectorIndex; [hybrid](diagrams/UC01-Hybrid-Sequence.mmd) |
| UC12 E5 | RecommendUseCase → RankingAdapter → bean uc12RecommendationIndex → VectorIndex.nearestWithin; [eligible ranking](diagrams/UC12-Eligible-Ranking-Sequence.mmd), không lấy global top-K rồi lọc |
| UC12 collaborative | [Contracts](diagrams/Fig-31-UC12-Collaborative-Contracts.png), [consent/event ERD](diagrams/Fig-12D-UC12-Consent-Interaction-ERD.png), [sequence](diagrams/UC12-Collaborative-Sequence.mmd); consent/affinity chỉ xếp hạng trong tập đủ điều kiện |
| Media | [SD10](diagrams/Fig-22B-SD10-Voice-Search.png), [SD11](diagrams/Fig-22C-SD11-Image-Search.png); SpeechRecognizer/ImageEncoder/ImageVectorIndex |
| Checkout/SD09/FR12 | CheckoutUseCase, OrderRepository, UtcJdbc, ProductJdbcMapper, CheckoutReconciliationJob, NotificationDispatchUseCase/Repository/Gateway |
| Frontend | Bootstrap static modules, CatalogDisplayReader/Repository và StorefrontController |
| Local provider | [Sequence](diagrams/Demo-Local-Sequence.mmd), DemoPaymentGateway/DemoNotificationGateway; production provider class giữ riêng theoprofile |

SD01 gốc đọc cùng Hybrid supplement; SD03/SD04/SD09 đọc cùng các supplement recovery/FPA/localprovider hiện hành. Helper enrichment là tooling pinned, không thêm class/domain/schema. Các ảnh `docs/diagrams/` là thành phần phân tích/thiết kế, không xóa chỉ vì có tên prompt/mốc xuất.

## Xuất lại Java

### Sinh trực tiếp trong Visual Paradigm

VPP đã lưu cấu hình **Instant Generator → Java**, tab **Model Elements**, gồm 271 classifier và 18 package (289 node được chọn), không chọn diagram. Giữ toàn bộ cây dưới hai package gốc `techzone` và `com`; cả bootstrap và 104 nested type đều phải được chọn. VP cần các node package để giữ cấu trúc thư mục, cùng các classifier con để sinh đủ file.

1. Đóng rồi mở lại `docs/reference/vpp/TechZone_Design_ORM.vpp`.
2. Mở **Tools → Code → Instant Generator → Java**. Giữ tab **Model Elements** và các lựa chọn đã lưu.
3. **Template directory:** `D:\pttkhttt\TechZone_Shop\tools\codegen\java-implementation`.
4. **Output path:** `D:\pttkhttt\TechZone_Shop\src\main\java`. Encoding **UTF-8** đã lưu riêng cho Instant Generator (`using_default_encoding=false`, `encoding=UTF-8`). Không cần đổi JVM encoding hoặc chạy lệnh sinh mã.
5. Bấm **Generate**. Nhận đủ 167 file tại `techzone/...` và `com/techzone/bootstrap/...`; giữ `pom.xml`, resources và cấu hình dự án để chạy ứng dụng như bình thường.

Nếu chuyển repo, chọn lại hai đường dẫn trên trong GUI. Template đọc compilation unit đã lưu trong VPP; không đọc Java cũ, không tự suy thân hàm từ sơ đồ. Cơ chế tùy chỉnh template/tagged value được VP [hỗ trợ chính thức](https://circle.visual-paradigm.com/docs/code-engineering/instant-generator/how-to-customize-code-generation-template/).

Giữ cả `tools/codegen/java-implementation` (template GUI hiện dùng) và `tools/vp-templates/java` (template cũ để đối chiếu), cùng các script `TechZone_*`, `JavaContractInventory.java` và test sinh mã. Đây là code phục vụ thiết kế/sinh mã, không phải artifact để dọn. Chỉnh `JavaParameter.vm` hoặc `JavaAttribute.vm` trong thư mục template cũ không thay đổi compilation unit đã lưu trong bundle; cập nhật logic Java theo quy trình capture bên dưới.

VP18.1 bị đệ quy khi chuẩn bị một số `Parameter.templateTypeBindInfo`. Mười ba tham số liên quan đã được lưu bằng biểu thức kiểu UML đầy đủ (`List<Long>`, `Map<Long, Double>`, generic lồng nhau) thay cho binding gây lỗi; ID tham số, tên, chữ ký, classifier và ORM vẫn giữ nguyên. Fingerprint cấu trúc được đồng bộ với manifest; payload Java không thay đổi. Không sửa JAR cài đặt VP.

Trong Java generator options, **Implement abstract operations** phải tắt (`implement-abstract-operations=false`). Các lớp concrete đã khai báo phương thức triển khai trong UML; bật tùy chọn này khiến VP tự thêm lại phương thức kế thừa rồi báo `ignore duplicate operation`. Không xóa phương thức hoặc quan hệ kế thừa để xử lý cảnh báo. Công cụ Configure lưu lựa chọn này trong VPP. Wrapper kiểm cả log duplicate operation, StackOverflow và dòng `[Error]`, kể cả khi VP trả mã thành công.

Lượt kiểm sạch cảnh báo trùng operation nằm tại `out/reports/vpp-duplicates-20261204/results.json`. Lượt kiểm trực tiếp source người dùng vừa xuất tại `out/reports/exported-20261204/` đạt 120 unit/129 PG, browser/HTTP/fallback, 11 hành trình và checkout đủ 292 SKU trên DB riêng; xem [kiểm thử hiện hành](TESTING.md#nghiệm-thu-hiện-hành). Các kết quả này tách biệt với lượt kiểm engine/cấu hình GUI dưới đây.

Kiểm chứng mới tại `out/reports/vpp-gui-20261204/results.json`: engine đọc cấu hình GUI đã lưu, không truyền template/package/language; chỉ đổi output sang thư mục chứng cứ trống. JVM Windows-1252 vẫn sinh UTF-8, đủ 166 file khớp hash bundle, không StackOverflow và javac21 đạt. Đây là kiểm tra engine và cấu hình; chưa tự động bấm trên desktop. GUI sinh cùng nội dung Java; wrapper bên dưới bổ sung kiểm tra hash/structure/javac và journal trước khi ghi.

### Sinh bằng lệnh có kiểm tra trước khi ghi

Cần Python3.11, Visual Paradigm18.1, JDK21 và Docker đang chạy. Giữ `pom.xml`, resources, tools và cấu hình dự án. Không cần source Java cũ hay bản backup để sinh.

```powershell
python tools/TechZone_Generate_Java.py --vp "C:\Program Files\Visual Paradigm 18.1" --project docs/reference/vpp/TechZone_Design_ORM.vpp --mode implementation --out src/main/java --javac out/jdk21/jdk-21.0.13.1+2/bin/javac.exe
```

Thay `--javac` bằng JDK21 của bạn nếu khác; cũng có thể dùng JAVA_HOME/PATH. Lần đầu, công cụ resolve dependency từ đúng `pom.xml` bằng Maven container tạm có ownership; cache tại `out/codegen/dependencies/<pom-sha256>/`, được kiểm toàn bộ JAR hash trước reuse. Có thể truyền `--classpath "<dependency-directory>/*"` nếu đã chuẩn bị dependency.

Đích gốc là **`src/main/java`**: VP tạo `techzone/...` và `com/techzone/bootstrap/...`. Không chọn thư mục gốc `src/main/java/techzone` trong GUI vì VP sẽ thêm package vào đường dẫn. Wrapper hiểu đích này và chuẩn hóa về Java root để cũng sinh đủ bootstrap.

Chế độ `implementation` đọc manifest, Java và template từ chính VPP; kiểm source/template hash, cấu trúc UML, tập file và nội dung thực tế do Instant Generator sinh; bắt buộc javac21 thành công trước khi ghi. Thiếu payload, sai hash hoặc UML đổi mà chưa sync implementation đều dừng, không fallback sang skeleton hoặc Java cũ. Ghi file có journal/rollback; file Java ngoài manifest bị từ chối. File hiện có khác nội dung cần `--overwrite` sau review. Thư mục source trống không cần cờ này.

`--mode design` vẫn xuất skeleton để xem thiết kế, mặc định chỉ package `techzone`; chế độ này luôn chặn output trong `src`. Không dùng skeleton để thay bản triển khai chạy ứng dụng.

### Cập nhật implementation trong VPP

Sau khi sửa Java: chạy kiểm thử, đóng project trong VP, tạo inventory mới bằng `JavaContractInventory.java` với dependency classpath thật, rồi capture vào VPP:

```powershell
python tools/TechZone_Implementation_Model.py --project docs/reference/vpp/TechZone_Design_ORM.vpp --source-root src/main/java --inventory out/codegen/java-contracts.json --report out/reports/implementation-capture.json
python tools/TechZone_Configure_Instant_Generator.py --project docs/reference/vpp/TechZone_Design_ORM.vpp
```

Inventory dùng javac để lấy kiểu thật. Capture giữ ID/mapping ORM hiện có, thêm classifier cần thiết, lưu implementation và fingerprint cấu trúc; không thay SQL hay dữ liệu nghiệp vụ. Công cụ Configure cập nhật lựa chọn/template/UTF-8 của GUI và chuẩn hóa biểu diễn tham số generic; chỉ đọc bundle trong VPP, kiểm template hash, không đọc source Java. Trước khi sửa, công cụ giữ bản VPP khôi phục và journal tại `out/codegen/recovery/`; SQLite transaction rollback nếu ghi lỗi. Kiểm lại một lượt sinh vào thư mục trống trước khi bàn giao. Tool `TechZone_Repair_Java_Model.py` phục vụ dependency/generic của skeleton; sau đó phải sync lại bundle và cấu hình GUI. Không tự capture Java mỗi lần generate, vì yêu cầu là sinh được ngay cả khi Java không còn.

### Bằng chứng tái sinh

`demo_reproduction_test.py --from-vpp --verify-generated` bỏ qua hoàn toàn `src/main/java` khi tạo workspace sạch, assert ban đầu 0 Java, sinh từ bản VPP đã copy, kiểm đủ 166 unit và hash, chạy Maven/unit/PG trên chính source sinh ra rồi khởi động DEMO mới. JWT/AI, catalog, checkout, replay/stock và FR12 restart được kiểm trên database riêng. Bằng chứng tại `out/reports/vpp-roundtrip-20261204/`; source chính và database đang dùng được giữ nguyên.

`project_consistency_audit.py` kiểm toàn bộ top-level model, gồm bootstrap, cùng nested type/enum và schema thực. `TechZone_Catalog_ERD.py` giữ kiểm 47 bảng/339 cột/59 FK và 37 mapping ORM (`TechZone_Rebuild_ERD.py`). Kiểm schema/tên method không thay biên dịch, unit/PG hoặc demo nghiệm thu.

## Đồng bộ PNG và hình nhúng trong Word

`tools/TechZone_Export_Diagrams.py` xuất **38 PNG native** từ model VPP hiện tại bằng ExportDiagramImage của Visual Paradigm, đồng thời thay ảnh nhúng trong `TechZone_Report.docx` bằng đúng bytes PNG. Activity UC12 và SD02 thể hiện E5 + CF có consent, RRF60 và kiểm lại eligibility; Figure 12D/31 bổ sung consent/event ERD và contract collaborative. Figure 12C/30 cũng đã được nhúng vào báo cáo. Logo và các hình khái quát ban đầu trong Word giữ nguyên.

Cần đóng project trong VP và báo cáo trong Word trước khi cập nhật. Dùng Python venv có `python-docx` và Pillow; mọi thao tác chuẩn bị thực hiện trên bản tạm, giữ bản VPP/Word/PNG trước cập nhật và journal trong `out/codegen/recovery/`, rollback nếu ghi lỗi. Công cụ kiểm 166 payload Java không đổi, đủ file ảnh và từng PNG đều có trong Word theo SHA-256; không sửa Java/SQL và không thay nội dung triển khai từ sơ đồ.

```powershell
out/browser-test-venv/Scripts/python.exe tools/TechZone_Export_Diagrams.py --vp "C:\Program Files\Visual Paradigm 18.1" --evidence-dir out/reports/diagrams-new-run
```

Luôn chọn evidence-dir mới. Lượt đồng bộ hiện tại tại `out/reports/diagram-sync-20261204-v2/`; lượt đầu thay 34 ảnh đã có và thêm 4 ảnh còn thiếu, lượt cuối kiểm lại cả 38 ảnh. Đây là ảnh xuất từ UML native, không phải ảnh chụp màn hình thay cho model chỉnh sửa được.

## Checksum canonical

SHA-256 được cập nhật cùng nội dung hiện hành; công cụ consistency cũng sinh checksum source/design cho mỗi lần chạy. Không phải bằng chứng thay thế kiểm thử hành vi.

| Artifact | SHA-256 |
| --- | --- |
| `TechZone_Report.docx` | `c66cf30a28ffc725b3684ac153a1ff50946c552c4a2541a1de3e2a82c7ec43c9` |
| `TechZone_Design_ORM.vpp` | `28bfd0fe38feb8747d82b1a58a079b0416aad9637714c1f9162e695857c58d3e` |
| `TechZone_PostgreSQL.sql` | `68fb9ce76a9df1ae3c9818d03a376065d33eb1683b9cf20b2477ffa6dd5df139` |

UC12/FR06 supplement hiện hành: native diagram **TechZone - UC12 Collaborative Personalization Contracts** thêm InteractionController, InteractionUseCase và CollaborativeRecommender cùng tham số/kiểu trả về của contract mới; **TechZone - UC12 Consent and Interaction ERD** hiển thị shared PK profile, customer và interaction_event. SD02/Activity UC12 có ghi chú hợp đồng mới. SQL có personalization_profile/event_key; mapped InteractionEvent có UUID eventKey. Sequence chuẩn bổ sung tại [UC12 collaborative](diagrams/UC12-Collaborative-Sequence.mmd). `tools/TechZone_Collaborative_Design.py` cập nhật additive model, không generate Java. Helper/bootstrap hiện có trong implementation bundle; skeleton và implementation là hai chế độ xuất riêng.
