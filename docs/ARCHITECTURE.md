# Kiến trúc TechZone

Một source, Compose `techzone-demo`, driver `tools/primary.py`. PostgreSQL17, Keycloak/JWT, Spring Boot và ba AI worker chạy local; state riêng ở `out/demo/`. DemoPaymentGateway/DemoNotificationGateway triển khai port hiện có, không thay checkout/SD09/outbox. Chỉ cấp bean trong demo, từ chối mixed production profile/DB. Phạm vi nghiệp vụ và schema giữ nguyên.

VPP hiện chứa cả model thiết kế và implementation bundle: 167 Java compilation unit/271 type có tên, bao gồm helper/bootstrap. Custom template chính thức của Instant Generator đọc code đã lưu trong VPP; không suy ra nghiệp vụ từ sơ đồ. Chế độ `implementation` sinh được khi Java trống, giữ annotation/constructor/body/record, kiểm hash và javac trước publication, có journal/rollback. Mode `design` phục vụ skeleton review. Java runtime vẫn chỉ có một cây `src/main/java`; [hợp đồng tái sinh](VPP_CODE_MAP.md#xuất-lại-java).

## Giao diện và HTTP

SD11: `ImageSearchController → ImageSearchUseCase → QueryImageStore/ImageVectorIndex → LocalImageVectorIndex/ImageEncoder → local SigLIP`. Interface ảnh độc lập `VectorIndex`; không đổi UC12/text/ASR routing. `CatalogRequestParser` dùng chung GET/POST image; sau visual retrieval, `CatalogSearchReader` đọc current gate/all filters trước group/sort/page. `ImageCatalogSnapshot` dùng cùng mapping IMAGE của `FileCatalogIndexAdapter`, chỉ dùng licensed raster với hash hiện hành. Không transaction DB trong encoder, không bảng/migration mới, không ghi query image. Chi tiết [Thiết kế ảnh](AI_DESIGN.md).

SD10: `VoiceSearchController → TranscribeVoiceUseCase → VoiceAudioStore/SpeechRecognizer → LocalWhisperRecognizer`, gọi worker faster-whisper local ngoài transaction DB. API trả editable transcript, không tự gọi `SearchUseCase`. Sau khi client xác nhận, GET UC01 dùng đúng pipeline hiện có với filter/gate/fallback. Voice POST được public; giới hạn actual media, deadline và cleanup xem [Thiết kế voice](AI_DESIGN.md). Không có bảng, migration hoặc quan hệ nghiệp vụ mới. UI ghi âm/xác nhận gọi API hiện hành.

Spring Boot phục vụ HTML và Bootstrap từ [static/](../src/main/resources/static/). JavaScript gọi REST API cùng địa chỉ bằng `fetch()`. Presentation phục vụ tìm kiếm UC01, so sánh UC02, giỏ UC03, checkout UC04 và gợi ý UC12. Presentation ánh xạ giữa HTTP và use case. Quyền sở hữu, giá và trạng thái đơn được kiểm tra ở backend.

## Các tầng và hướng phụ thuộc

| Tầng | Package trong Java đã xuất | Trách nhiệm |
| --- | --- | --- |
| Presentation | `techzone.presentation.controller` | Nhận dữ liệu web, lấy context từ principal đã xác thực, chuyển input sang kiểu ứng dụng, gọi use case và ánh xạ kết quả ra HTTP. |
| Application | `techzone.application.service` | Điều phối use case, transaction, xác minh quyền sở hữu theo nghiệp vụ, nhánh retry và gọi gateway. `CheckoutResult` thuộc tầng này. |
| Domain | `techzone.domain.*` | Hồ sơ và tài khoản, catalogue và SKU, giỏ hàng, đơn hàng, thanh toán, kho, giao hàng, bảo hành, gợi ý. Bảo toàn bất biến và các chuyển trạng thái. |
| Infrastructure | `techzone.infrastructure` | Repository, cổng thanh toán/giao hàng, ranking, lưu trữ và ánh xạ PostgreSQL. Chứa mã truy cập dữ liệu và tích hợp nhà cung cấp. |

Trong `TechZone_Design_ORM.vpp`, các contract như `PaymentGateway`, `DeliveryGateway`, `OrderRepository` và `InventoryRepository` nằm dưới `techzone.infrastructure`. Các use case xuất từ mô hình import package này. Giữ đúng package khi bổ sung logic vào baseline. Chuyển contract sang package khác cần một thay đổi kiến trúc có đồng bộ UML, mã, adapter và test.

Ba tuyến chính là `SearchController → SearchUseCase → CatalogRepository`, `CartController → CartUseCase → CartRepository` và `CheckoutController → CheckoutUseCase → OrderRepository / InventoryRepository / PaymentGateway`. `CustomerRepository.findByAuthSubject` phục vụ ánh xạ chủ thể đã xác thực sang khách hàng phía máy chủ. `customerId` trong chữ ký Java là ngữ cảnh nội bộ đã xác minh. Ở API giỏ và checkout, backend tìm giỏ hiện tại bằng `CartRepository.findByCustomerId` rồi truyền ID đã xác minh vào chữ ký Java. So quyền sở hữu giỏ và đơn ở biên use case theo nghiệp vụ.

Nguồn [Report](reference/TechZone_Report.docx), mục 4.4.1, 4.4.4, 4.4.5 và Bảng 22. [Hình 13 — Layered Architecture](diagrams/Fig-13-Layered-Architecture.png) · [Hình 23 — Implementation Contracts](diagrams/Fig-23-Implementation-Contracts.png) · [Hình 11 — Class Design](diagrams/Fig-11-Class-Design.png).

## Tìm kiếm và gợi ý

UC01 đi qua `SearchController.searchProducts → SearchUseCase.executePage → CatalogRepository` để đếm và phân trang theo cùng bộ lọc. UC01 hiện bổ sung ứng viên ngữ nghĩa qua `VectorIndex` và đọc lại qua `CatalogSearchReader`/catalog hiện hành. UC02 dùng dữ liệu biến thể của catalog để so sánh. UC12 xác minh cặp được duyệt và tồn trước và sau ranking. Backend xác thực owner nếu gọi với ngữ cảnh giỏ. Chữ ký công khai dùng SKU chính và limit. Với `context=cart`, dùng overload nhận cart ID lấy từ principal đã xác thực. Hai chữ ký chia sẻ cùng bước kiểm tra tương thích và tồn. Xem [AI_DESIGN.md](AI_DESIGN.md).

Sau UC12, Presentation ghép `productId` và ảnh vào DTO qua `CatalogDisplayReader.readImages`/`CatalogDisplayRepository.images`, chỉ cho tập SKU đã đủ điều kiện. Kho ảnh kiểm môi trường/quyền và hash trước khi trả metadata. Browser dùng URL ảnh local đã duyệt; bấm ảnh/tên gọi lại API chi tiết bằng productId/variantId của backend. Không dùng ảnh hoặc việc ẩn badge xác minh để thay đổi eligibility.

UC12 DEMO bật E5 ranking với `RankingAdapter → uc12RecommendationIndex → LocalTextVectorIndex.nearestWithin`. Bean độc lập UC01, đọc cùng artifact TEXT đã kiểm hiện hành, nhưng tính cosine/top-K trong tập ID được use case cho phép. Không ngưỡng retrieval để suy compatibility. Query/encode không giữ transaction DB; kiểm snapshot trước/sau encode và kiểm lại rule/tồn/giỏ sau xếp hạng. Lỗi quay về `RULES_FALLBACK` với `modelVersion=null`; khi tắt hoặc không có ứng viên trả `RULES`.

### Đầu vào ảnh và giọng nói trong UC01

Giọng nói bổ sung một adapter ASR ở infrastructure. Presentation cho khách chỉnh bản chép lời rồi dùng lại API tìm kiếm. Ảnh dùng adapter trích đặc trưng và chỉ mục ảnh riêng ở infrastructure. Application lấy ID ứng viên rồi kiểm tra trạng thái sản phẩm cha và bộ lọc hiện hành qua catalog. Xử lý media và truy vấn chỉ mục diễn ra ngoài transaction catalog. Security hiện mở GET catalog và hai POST `/api/products/search/voice/transcriptions`, `/api/products/search/image`; các API giỏ/checkout/order vẫn yêu cầu principal hợp lệ. [Hợp đồng thiết kế và nghiệm thu](AI_DESIGN.md#7-api-trạng-thái-và-nghiệm-thu).

## Biên transaction

| Thao tác | Dữ liệu cần nhất quán |
| --- | --- |
| Sửa giỏ | Quyền sở hữu, trạng thái giỏ và cập nhật dòng hàng phải nhất quán với checkout cạnh tranh. Xác minh việc sửa giỏ dưới cơ chế khóa hoặc kiểm soát đồng thời của persistence. |
| Nhập catalog | Đọc và parse nguồn trước transaction ghi. Preview là batch bất biến theo hash. Transaction import khóa batch, áp item đã duyệt và ghi catalog cùng provenance. Tồn và compatibility thuộc luồng nghiệp vụ riêng. `refresh-index` chạy sau commit, dựng manifest JSONL và ghi trạng thái riêng để retry. Xem [các ca hồi quy 8A](AI_DESIGN.md#7-api-trạng-thái-và-nghiệm-thu). |
| Khởi tạo checkout | Một giao dịch ghi đơn `PENDING_PAYMENT` và các dòng, snapshot `ShippingContact` + `FullName` người nhận, payment attempt `PENDING`, giữ tồn với hạn chung 15 phút và khóa giỏ. Commit trước khi gọi provider. |
| Nhận kết quả | Tương quan order, attempt, method và bằng chứng. Ghi `GatewayPaymentResult` và cập nhật payment, order, cart cùng phần tồn cần giải phóng theo giao dịch. Dùng guard để kết quả lặp không áp lại chuyển trạng thái hay giải phóng tồn lần nữa. |
| Đối soát | Lookup attempt đã lưu theo method và provider key, kể cả khi tiến trình dừng ngay sau commit. Gọi gateway ngoài giao dịch ghi. Nếu retry hợp lệ, ghi lookup một lần rồi áp kết quả lần retry bằng SD04. Trường hợp còn lại áp lookup một lần. Khi hết hạn, khóa đơn, giỏ, lượt giữ và số dư. Giải phóng lượng còn giữ một lần, mở lại giỏ của lượt checkout vừa hết hạn và giữ đơn ở `PENDING_REVIEW`. |

[SD03 — Checkout](diagrams/Fig-16-SD03-Checkout-Reservation.png) · [SD04 — Thanh toán](diagrams/Fig-17-SD04-Payment-Outcomes.png) · [SD09 — Đối soát](diagrams/Fig-22-SD09-Checkout-Reconciliation.png).

### Xác định đơn đang khóa giỏ

Dưới khóa hàng `shopping_cart`, checkout sở hữu khóa khi giỏ ở `CHECKOUT_PENDING` và đơn là đơn duy nhất của giỏ ở `PENDING_PAYMENT` hoặc `PENDING_REVIEW` có lượt giữ `HELD` với `quantity > consumed_quantity`. Xác định chủ khóa trước khi giải phóng. Xét `expiresAt` riêng khi xác nhận hoặc retry. Khi dữ liệu chỉ ra nhiều đơn cùng giữ hoặc không xác định được chủ, lưu bằng chứng để rà soát và giữ nguyên giỏ. SD03 và UC03 dùng cùng khóa hàng giỏ. `sales_order.cart_id` nối về giỏ và `order_item.order_id` nối các lượt giữ của từng đơn. Khi xác nhận hoặc retry, kiểm tra đủ lượt giữ còn hiệu lực cho từng dòng đơn.

## Ánh xạ PostgreSQL

- ERD nghiệp vụ có **33 bảng và 45 khóa ngoại**. DDL triển khai bổ sung 12 bảng vận hành catalog cùng 12 khóa ngoại, cùng bảng outbox `confirmation_notification` và một FK; bổ sung personalization_profile với một FK, nên schema hiện có **47 bảng, 339 cột và 59 khóa ngoại**. Các bảng bổ sung không tạo subtype nghiệp vụ mới. Dùng [DDL PostgreSQL](reference/TechZone_PostgreSQL.sql) và [Hình 12 — ERD](diagrams/Fig-12-PostgreSQL-ERD.png) để đối chiếu phần nghiệp vụ.
- `User` và `Product` dùng joined inheritance. Khóa chính subtype cũng tham chiếu bảng cha. `Payment` và ba subtype chia sẻ bảng `payment` với discriminator `payment_method`.
- `user_account.user_id` chia sẻ ID với `app_user`. Khóa của bảng quyền là `(user_id, role_code)`. `shopping_cart.customer_id` có UNIQUE, tạo một giỏ theo khách hàng.
- `shipping_contact.order_id` có UNIQUE. Mỗi hàng `full_name` thuộc một hồ sơ hoặc một shipping contact theo `ck_full_name_one_owner`. Snapshot của đơn lưu thông tin lúc mua, kể cả khi khách sửa hồ sơ hoặc sổ địa chỉ.
- `uq_sales_order_customer_request` ràng buộc khóa yêu cầu theo khách hàng. `payment.provider_key` là khóa duy nhất của attempt. `gateway_payment_result` lưu các quan sát theo attempt. Dữ liệu tiếp tục thao tác là phần phản hồi tạm thời.
- `stock_reservation` có UNIQUE theo `(order_item_id, inventory_balance_id)` và CHECK giới hạn `consumed_quantity`. Use case xác minh liên kết, SKU và kho phù hợp trước khi tiêu thụ tồn.
- Dùng `techzone_id_seq` để cấp ID độc lập. Bảng con dùng chung PK lấy ID bảng cha. Sau khi nhập ID thủ công, đặt sequence vượt ID lớn nhất trước khi ghi từ ứng dụng.
- SQL chuẩn kiểm tra một dòng mỗi SKU trong giỏ, lượng dương, số dư tồn không âm, enum hợp lệ và một địa chỉ mặc định mỗi khách. Trigger kiểm tra chủ giỏ của đơn, phương thức của kết quả gateway và SKU của lượt giữ.
- Lưu tiền dưới dạng decimal. Với cột `timestamp`, mọi biên JDBC dùng `UtcJdbc.timestamp(Instant)` để bind UTC `LocalDateTime`, và `UtcJdbc.getTimestamp` đọc với Calendar UTC. Test chạy JVM UTC lẫn Asia/Ho_Chi_Minh. Không dùng timezone mặc định của JVM để diễn giải dữ liệu cũ.
- `product.is_active` cùng `catalog_variant_commercially_allowed(variant_id, syntheticProfile)` quyết định hiển thị SKU. Hàm kiểm tra quyết định thương mại theo variant và dấu môi trường database; SKU TechAPI chưa có quyết định không được bán. Giỏ giữ dòng hàng nhưng tải SKU bị chặn như inactive để checkout từ chối; lịch sử đơn giữ nguyên snapshot. So sánh dùng thông số dù tồn bằng 0. Khi gợi ý, lọc thêm tồn bán được ở SKU phụ kiện.
- `RAM` và `STORAGE` lưu giá trị thập phân dạng text theo GB. Chuẩn hóa đầu vào trước khi lọc số. Baseline lọc SQL rồi sắp xếp có khóa phụ ổn định trước khi phân trang. Xem ranh giới giữa trang HTTP và danh sách Java trong [VPP_CODE_MAP.md](VPP_CODE_MAP.md#truy-vết).
- `catalog_import_batch`, `catalog_import_item`, `catalog_variant_provenance`, `catalog_image` và `catalog_index_refresh` là metadata vận hành, không thay thế các bảng `product`, `product_variant` hay `technical_spec`. Giá, tồn và compatibility tiếp tục thuộc dữ liệu nghiệp vụ TechZone.

Nguồn [Report](reference/TechZone_Report.docx), mục 4.2, 4.3.1–4.3.2 và Bảng 21–21A. [Hình 11A — Identity và shipping](diagrams/Fig-11A-Identity-and-Shipping.png) · [Hình 11B — Payment](diagrams/Fig-11B-Payment-Methods.png).

Bốn bảng quản trị mới: `catalog_environment` (mặc định PRODUCTION), `catalog_commercial_decision`, `technical_spec_verification` và `catalog_verified_at_correction`. Biên bản xác minh gắn chính xác thông số/giá trị/đơn vị/nguồn và timestamp; timestamp thu thập không phải xác minh. Import nguồn chỉ thay thông số chưa xác minh. CLI duyệt/xác minh thuộc môi trường vận hành tin cậy; nếu thêm HTTP phải lấy subject từ principal. Xem [migration và quy trình](CATALOG_GOVERNANCE.md).

8B.2 bổ sung `catalog_product_identity` để khóa/gộp model theo nguồn, `catalog_image_asset` lưu quyền/provenance/hash của raster và `catalog_image_binding` liên kết Product hoặc Variant. Preview có normalization_version trong unique key; batch lịch sử vẫn giữ nguyên nhưng không được replay như policy mới. SKU TechAPI từ batch cũ cần revalidation trước khi được đưa ra catalog. Nguồn ảnh được parse/validate trước transaction, chỉ nhận file/classpath được staging; không tải URL ngoài. Transaction kiểm tra reviewer/target và ghi asset/binding; file content-addressed chưa có binding nếu transaction lỗi không xuất hiện trong index. Rebuild kiểm tra SHA của file đã publish. Dùng thư mục ảnh/index riêng theo môi trường. [Chi tiết và giới hạn](CATALOG_GOVERNANCE.md).

## Khôi phục checkout và FR12

`CheckoutReconciliationJob` thuộc application, dùng lại `CheckoutUseCase.reconcile` và advisory lock theo order, không thêm endpoint công khai. Scheduler giới hạn 1–1000 đơn/lượt (mặc định 50), cursor theo ID quay vòng và catch lỗi từng đơn. Các thao tác gateway diễn ra ngoài transaction ghi. Sau restart, trạng thái order/attempt/hold đã commit là nguồn phục hồi; cursor có thể khởi động lại từ 0 mà không tạo payment attempt mới tùy tiện. Profile `catalog-cli` không kích hoạt scheduler.

Payment apply, retry và hết hạn khóa order, cart, reservations và balances trước khi đánh giá thời gian. Thời điểm kiểm tra là thời gian hiện tại sau khóa (hoặc thời điểm yêu cầu nếu muộn hơn); thời gian chờ khóa có thể làm lượt giữ hết hạn. Bằng chứng tiền thành công sau hạn chỉ được lưu ở PENDING_REVIEW, không CONFIRMED. UC08 và UC12 cùng chặn một cặp khi có bất kỳ rule false, kể cả tồn tại rule true.

`OrderRepository.savePaymentOutcome` thêm một outbox khi ghi CONFIRMED trong cùng transaction. `confirmation_notification.order_id` là PK/FK về `sales_order`; unique delivery_key, trạng thái PENDING/SENT/FAILED, số lần thử, next_attempt_at, sent_at và last_error được lưu bền. Transaction rollback không để lại thông báo. `NotificationDispatchUseCase` chỉ đọc hàng đã commit, lấy advisory lock, gửi qua `NotificationGateway` ngoài transaction ghi rồi cập nhật trạng thái. Sau lỗi hoặc mất acknowledgement, retry dùng cùng key. Adapter phải deduplicate theo key; database đơn thuần không thể bảo đảm gửi đúng một lần qua mạng. Adapter test dùng durable local inbox; provider production chưa được cấu hình.

`ProductJdbcMapper` dùng chung cho catalog/cart/order, hydrate đầy đủ các trường Computer/Smartphone/Peripheral/MobileAccessory và JSON list, giữ null. Không thêm ORM persistence engine hay repository công khai mới. [Class contracts](diagrams/Fig-24-Backend-Recovery-Contracts.png), [migration](migrations/20261125_backend_baseline.sql), [checklist](CATALOG_GOVERNANCE.md).

## UC01 semantic runtime

`SearchUseCase.executePage` không mở transaction xuyên qua encoder HTTP. `CatalogSearchReader.keywordPage` đếm/lấy trang baseline trong repeatable-read transaction; `eligibleCandidates` đọc lại và áp cùng predicate hard filters, nhưng bỏ điều kiện query text mềm. `SemanticCatalogSnapshot.capture` đọc coherent TEXT/provenance và scope trong read transaction ngắn trước/sau encoder. Lỗi catalog không bị biến thành một kết quả rỗng giả.

`TextEmbeddingClient` ở infrastructure chỉ gọi HTTP loopback với timeout. `LocalTextVectorIndex` hiện thực port `VectorIndex` có sẵn, dùng file immutable/checksummed, cosine exact, version model/tokenizer/recipe và snapshot scoped theo database/environment. `TextSearchConfiguration` tạo bean qualifier `uc01TextIndex` với defaultCandidate=false; unqualified UC12 không nhận adapter này. `CatalogIndexAdapter` không đổi contract, TEXT/IMAGE JSONL vẫn tách khỏi vector index.

RRF dùng thứ hạng lexical/semantic, chỉ xếp các đối tượng đã revalidate. Exact SKU đứng trước, tie ID, cắt trang sau cùng, capped total NULL. Giá/tồn luôn đọc từ PostgreSQL, không đi vào embedding. Source verified flags vẫn do Domain/A07 quyết định; dense similarity không sửa spec, giá, tồn, compatibility hay commercial decision. Cả missing/stale/corrupt/version mismatch/timeout đều về keyword. [Sequence](diagrams/UC01-Hybrid-Sequence.mmd), [native Class](diagrams/Fig-25-UC01-Hybrid-Text-Search.png).


## Frontend và read model

Các phản hồi đọc đơn mang sequence theo lần request/route; response cũ không được ghi đè lookup mới. Regression browser giữ phản hồi GET thật để tái hiện trước sửa và xác nhận sau sửa; không thêm logic chuyển trạng thái đơn ở frontend.

`static/index.html` + Bootstrap5/ES modules giữ HTTP trong presentation: `api.js` nhận config public, timeout/status/auth headers; `storefront.js` điều phối view; `ui.js` tạo DOM text-safe. `SearchController.getProduct → CatalogDisplayReader → SearchUseCase.viewProduct/CatalogDisplayRepository` đọc coherent eligible variants, backend availability, licensed image binding/hash/purpose và provenance UTC. Detail DTO thêm availability/images/sources; comparison value thêm verified độc lập known. Không đọc JDBC từ controller/JavaScript, không thêm bảng. [Class](diagrams/Fig-28-Prompt12-Storefront-Contracts.png), [sequence](diagrams/Prompt12-Storefront-Sequence.mmd).

`GET /api/storefront/config` công khai mode/test flag và header name chỉ ở test; không lộ secrets. Credential memory-only, production không gửi/nhận header test. Checkout lưu key + frozen payload/orderId trong tab session theo identity scope, xóa khi logout/đổi identity. Dữ liệu này không thay owner/fingerprint/price/stock guards của backend. Pending polling chỉ GET, không xác nhận thanh toán; mất mạng backoff, auth/owner error xóa view riêng tư. NextAction null không được tự phục hồi từ response cũ. Demo dùng Keycloak/OIDC thật, payment/inbox adapter local và database riêng; provider production chưa được nghiệm thu.

### Validation và consistency

- Giá min/max: không âm, biểu diễn chính xác `numeric(19,2)` (tối đa17chữ phần nguyên/2chữ thập phân). Numeric literal tối đa64ký tự, precision/absolute scale trước chuẩn hóa tối đa32; không clamp/round/bỏ filter. Số0 với exponent cực lớn cũng400. Technical minimum theo `numeric(19,6)`; RAM/STORAGE chuẩn hóa GB có tối đa3chữ thập phân, tối đa1.000.000.000GB, TB=1000GB. Exponent không được chấp nhận cho cú pháp capacity có đơn vị. Keyword/hybrid/image dùng cùng policy; capacity hay min numeric sai400 trước encoder/JDBC.
- Required text dùng Unicode whitespace gồm NBSP/NEL/BOM; country kiểm `[A-Za-z]{2}` trước uppercase. Nested DTO/API/domain/UI cùng điều kiện; input sai400, không order/payment/reservation.
- New checkout yêu cầu email profile hợp lệ theo policy ASCII có local part≤64, total≤254, domain≥2label hợp lệ; không DNS lookup/không tự trim hoặc đổi email. Thiếu/sai trả400 với detail yêu cầu confirmation email trước tạo đơn/giữ tồn. Matching replay kiểm fingerprint trước precondition mới và không bị chặn bởi thay đổi profile sau commit.
- Nonlocking OrderRepository aggregate load dùng transaction read-only REPEATABLE_READ ngắn khi không có transaction; tham gia transaction ghi sẵn có để giữ read-your-writes. `viewOrder` có REQUIRES_NEW read-only REPEATABLE_READ, kết thúc trước gateway. Không giữ snapshot/lock qua gateway/AI.
- Initial/replay/GET continuation đều tra cứu read-only saved provider key/method, có expiry và pre/post full-lock deadline checks. Lookup không initiate/renew/charge, không thay payment/order state; thiếu/lỗi/hết hạn trả null+RECONCILING để UI theo dõi SD09. GET không tự thực hiện thanh toán. Provider chưa hỗ trợ có default null an toàn.
- Scheduler SD09 quét ID trước hydrate và nâng cursor trước per-order reconcile; một aggregate lịch sử hỏng không chặn các đơn sau. Không tự sửa shipping snapshot hỏng; lưu log ID/loại lỗi để xử lý dữ liệu có review.
- Outbox `FAILED/INVALID_RECIPIENT` là terminal cho tự động dispatch. Migration mới xử lý PENDING thiếu/blank recipient, dispatcher xử lý format sai khác; không thay recipient lịch sử theo profile mới. Lỗi provider tạm thời vẫn PENDING/retry và delivery key cũ. Recovery chỉ do operator có review: kiểm đích hợp lệ/đồng ý, sửa đúng row và requeue PENDING với nguyên delivery_key, sent_at NULL; không requeue SENT và không generate key mới. Không có API recovery/email provider production mới.

Database cũ áp [migration FPA](migrations/20261126_final_project_remediation.sql) **sau** backend baseline. SQL canonical khởi tạo database mới đã có FAILED; vẫn có thể áp migration lặp lại. Chỉ migrate database được phê duyệt.

UC12 cá nhân hóa: Presentation xác thực owner; InteractionUseCase điều phối consent/view/cart-after-commit; DiscoveryRepository thực hiện JDBC/khóa consent/retention; CollaborativeRecommender tính cosine và RRF trên tập đủ điều kiện. Không giữ transaction DB qua E5. Xem hợp đồng [UC12/FR06](USE_CASES.md#uc12-collaborative-và-phạm-vi-fr06).
