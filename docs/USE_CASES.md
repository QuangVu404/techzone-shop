# Use case và hợp đồng TechZone

Phạm vi coding: UC01/02/03/04/12 cùng UC08/09/SD09, catalog/FR12/auth/UI. Cấu hình local dùng Keycloak thật và payment/inbox adapter local; không yêu cầu use case tổng quan ngoài phạm vi.

## UC01

**Tìm và lọc thiết bị theo thông số kỹ thuật.**

1. `GET /api/products` gọi `SearchController.searchProducts` rồi `SearchUseCase.executePage`. Chuẩn hóa query, bộ lọc kỹ thuật, trang và kích thước trang. Với `RAM` và `STORAGE`, chuyển giá trị yêu cầu về GB theo quy ước thập phân (1 TB = 1.000 GB), so sánh theo số và dùng khóa phụ ổn định khi phân trang.
2. Baseline hiện tại áp dụng từ khóa, bộ lọc bắt buộc và điều kiện catalog trước khi sắp xếp và phân trang. Repository đếm tổng theo cùng điều kiện.
3. Chỉ ghi `SearchRequest` khi chính sách cho phép. Khi mở chi tiết, `viewProduct` kiểm tra lại sản phẩm hoạt động và truy xuất variant/spec.
4. Trả danh sách rỗng khi không có kết quả. Trả 404 khi sản phẩm chi tiết không tồn tại hoặc không còn hoạt động.

**Nghiệm thu baseline.** Truy vấn không kết quả trả danh sách rỗng. Kiểm tra thứ tự, tổng và bộ lọc trước khi phân trang, cùng điều kiện cho phép log. Sản phẩm vừa bị vô hiệu hóa trả 404 ở API chi tiết.

**Nghiệm thu hybrid.** Với `sort=relevance`, hợp nhất ứng viên từ khóa và semantic, xác minh điều kiện bắt buộc rồi xếp hạng trước khi cắt trang. SKU khớp chính xác được ưu tiên khi đạt bộ lọc. Kết quả sai thông số bị loại dù có điểm cao. Khi chỉ mục lỗi, API dùng baseline từ khóa. Xem [hợp đồng tìm kiếm ngữ nghĩa](AI_DESIGN.md#2-uc01-tìm-kiếm-bằng-văn-bản).

Nguồn [Report](reference/TechZone_Report.docx), mục 2.4.2, 3.2 và 4.4.2.1. [Hình 6 — Activity](diagrams/Fig-06-UC01-Catalogue-Activity.png) · [Hình 14 — SD01](diagrams/Fig-14-SD01-Search.png).

### Hai luồng đầu vào bổ sung của UC01

- Giọng nói dùng [Hình 6A](diagrams/Fig-06A-UC01-Voice-Activity.png) và [SD10](diagrams/Fig-22B-SD10-Voice-Search.png). Khách xem và xác nhận bản chép lời trước khi gửi truy vấn đến API tìm kiếm văn bản.
- Ảnh dùng [Hình 6B](diagrams/Fig-06B-UC01-Image-Activity.png) và [SD11](diagrams/Fig-22C-SD11-Image-Search.png). Truy hồi ảnh lấy ID ứng viên rồi dùng catalog hiện hành và bộ lọc UC01 để trả sản phẩm tương tự.

[Hợp đồng, lỗi và nghiệm thu](AI_DESIGN.md#7-api-trạng-thái-và-nghiệm-thu). Hai luồng này dùng chung các điều kiện catalog của UC01.

## UC02

**So sánh thông số nhiều biến thể** theo FR04. Dùng `SearchController.compareVariants(List<Long>)`, `SearchUseCase.compareVariants(List<Long>)` và `CatalogRepository.findVariantsByIds(List<Long>)`. Đối chiếu các variant ID với catalog hiện hành, giữ thứ tự người mua chọn và báo rõ biến thể không còn hoạt động hoặc thông số chưa biết. So sánh thông số giúp người mua đánh giá. SKU hiển thị khi biến thể tồn tại và sản phẩm cha đang hoạt động. UC02 vẫn so sánh SKU hết tồn. Kết luận phụ kiện tương thích cần căn cứ UC12.

**Nghiệm thu.** Hai SKU của cùng một sản phẩm vẫn giữ hai bộ thông số. Loại trùng ID, kiểm tra SKU thiếu hoặc không còn hoạt động và hiển thị rõ trường thiếu dữ liệu. UI và API so sánh thuộc phạm vi coding. Yêu cầu có ít nhất hai ID riêng biệt sau khi loại trùng. Nếu SKU thiếu hoặc sản phẩm cha bị vô hiệu hóa, API trả 404 để người mua điều chỉnh lựa chọn.

Nguồn [Report](reference/TechZone_Report.docx), mục 2.4.4, 2.5.4 và 4.4.2.7. [Hình 7A — Activity](diagrams/Fig-07A-UC02-Compare.png) · [Hình 22A — SD14](diagrams/Fig-22A-SD14-Comparison.png).

## UC03

**Quản lý một giỏ lưu bền theo khách hàng.**

1. Ánh xạ principal sang `Customer` đã xác thực. Backend tìm giỏ duy nhất qua `CartRepository.findByCustomerId` và tạo khi lần đầu đọc hoặc thêm hàng. Hai yêu cầu khởi tạo cạnh tranh phải cùng quy về một giỏ. Truyền `customerId` và `cartId` đã xác minh vào contract Java; API thao tác với giỏ hiện tại của principal.
2. Cho đọc các dòng và subtotal. Khi đăng nhập lại, tải cùng giỏ đã lưu.
3. Khi thêm hoặc đổi số lượng, kiểm tra SKU, số lượng dương và tồn có thể bán. Lưu một dòng cho mỗi cặp giỏ và SKU rồi trả subtotal cập nhật. Database từ chối lượng không dương và dòng trùng. Giỏ mô tả nhu cầu mua, giữ tồn diễn ra tại checkout.
4. Từ chối chỉnh sửa giỏ `CHECKOUT_PENDING`. Vẫn cho đọc giỏ. Xác nhận đơn xóa các dòng đã mua. Khi thanh toán bị từ chối dứt khoát, mở lại giỏ với các dòng cũ.

**Nghiệm thu.** Hai lần tải sau đăng nhập trả cùng giỏ. Từ chối số lượng không hợp lệ, vượt tồn, SKU không phù hợp và caller khác chủ. Khi checkout cạnh tranh với sửa hoặc xóa dòng, giỏ đang khóa giữ nguyên và vẫn đọc được.

Nguồn [Report](reference/TechZone_Report.docx), mục 2.4.3, 4.4.2.5 và 4.4.5. [Hình 7 — Activity](diagrams/Fig-07-UC03-Cart-Activity.png) · [Hình 21 — SD08](diagrams/Fig-21-SD08-Persistent-Cart.png).

## UC04

**Tạo đơn, giữ tồn và xử lý thanh toán.** UC08 kiểm tra giỏ và tồn, UC09 xử lý thanh toán. SD09 xử lý các giao dịch thanh toán đang chờ.

### SD03 — Tạo đơn và giữ tồn

1. Xác thực khách hàng có `UserAccount` ở `ACTIVE` và dùng giỏ hiện tại đã xác minh như UC03. Nhận shipping contact, tên người nhận, phương thức thanh toán, tổng tiền kỳ vọng và `Idempotency-Key`. Backend cung cấp `customerId` và `cartId` cho contract checkout.
2. Tìm đơn bằng `(customerId, requestKey)`. Fingerprint phiên bản hóa dựa trên giỏ, snapshot liên hệ, phương thức và tổng tiền kỳ vọng. Với khóa đã dùng, tính lại fingerprint theo phiên bản lưu ở đơn gốc từ dữ liệu trong yêu cầu. Cùng fingerprint trả đơn cũ cùng thông tin tiếp tục còn dùng được, kể cả khi giỏ đã đổi trạng thái hoặc không còn dòng hàng. Cùng khóa với fingerprint khác trả 409. Khi hai yêu cầu cạnh tranh, dùng constraint duy nhất và tải lại đơn đã ghi để so fingerprint.
3. Với khóa chưa dùng, kiểm tra giỏ `OPEN` và có hàng, địa chỉ, giá, compatibility và tồn khả dụng. Khóa hàng giỏ như khi sửa giỏ trong UC03 và xác nhận lại các điều kiện có thể thay đổi. Chỉ tạo checkout mới khi giỏ `OPEN` và không còn đơn đang chờ có lượt giữ `HELD` với số lượng chưa tiêu thụ.
4. Ghi đơn ở `PENDING_PAYMENT` và dòng đơn, snapshot `ShippingContact` + `FullName`, payment attempt ở `PENDING` với provider key ổn định, giữ tồn và khóa giỏ thành `CHECKOUT_PENDING` trong cùng giao dịch. Gán cùng hạn `expiresAt = checkoutStartedAt + 15 phút` cho mọi lượt giữ. Nếu giữ tồn thất bại, rollback.
5. Sau commit, dùng attempt đã lưu để gọi nhà cung cấp trong SD04.

### SD04 — Áp dụng kết quả thanh toán

Trong transaction, khóa đơn, giỏ và các lượt giữ liên quan. Kiểm tra thời điểm áp dụng với hạn `expiresAt` và xác minh checkout hiện tại còn sở hữu khóa giỏ. Dưới khóa hàng `shopping_cart`, checkout sở hữu khóa khi giỏ ở `CHECKOUT_PENDING` và đơn là đơn duy nhất của giỏ ở `PENDING_PAYMENT` hoặc `PENDING_REVIEW` có lượt giữ `HELD` với `quantity > consumed_quantity`. Xác định chủ khóa trước khi giải phóng. Xét `expiresAt` riêng khi xác nhận hoặc retry. Khi dữ liệu chỉ ra nhiều đơn cùng giữ hoặc không xác định được chủ, lưu bằng chứng để rà soát và giữ nguyên giỏ. Xét tính hợp lệ của lượt giữ trước khi áp dụng kết quả theo bảng dưới đây.

| Điều kiện | Kết quả |
| --- | --- |
| Thẻ đã capture, hoặc authorization được policy provider đang dùng cho phép xác nhận | Xác nhận khi bằng chứng và điều kiện nghiệp vụ phù hợp. |
| Chuyển khoản có reference và số tiền đã xác minh, hoặc e-wallet có kết quả thành công đã xác minh | Xác nhận khi dữ liệu khớp attempt. |
| Từ chối dứt khoát | Hủy đơn, giải phóng phần còn giữ, mở lại giỏ và giữ các dòng cũ. |
| Gateway xác lập kết quả đang chờ | `PENDING_PAYMENT`. Giữ giỏ và lượt giữ còn hiệu lực để đối soát. |
| Timeout hoặc kết quả không đủ bằng chứng | `PENDING_REVIEW`. Chuyển sang đối soát và giữ giỏ/lượt giữ khi còn hiệu lực. |
| Đến hoặc qua hạn, hoặc checkout đã mất khóa giỏ | Xử lý hết hạn một lần nếu còn lượt giữ. Ghi quan sát để đối soát. Kết quả đến muộn không đổi trạng thái giỏ của checkout khác. |

Phân biệt `GatewayPaymentState`, `PaymentStatus` và `OrderStatus`. Đối chiếu attempt, phương thức, reference và số tiền theo policy. Gọi `OrderRepository.appendGatewayResult` để ghi quan sát. Áp chuyển trạng thái và các ghi trên đơn, payment, giỏ, tồn trong transaction có guard. Kết quả cũ hoặc lặp không được làm đơn đã xác nhận quay lại chờ hoặc giải phóng tồn lần nữa. Trả `CheckoutResult` với `SalesOrder` và `nextAction` đáng tin còn hiệu lực nếu có.

### SD09 — Đối soát

1. Lấy đơn `PENDING_PAYMENT` hoặc `PENDING_REVIEW` đã lưu qua `findNextPendingCheckout` / `findPendingCheckout`.
2. Xử lý lượt giữ đã đến hạn trước khi quyết định retry. Lookup gateway bằng method và provider key của attempt đang đối soát. Đối chiếu kết quả lookup với guard của SD04 trước khi quyết định retry.
3. Chỉ retry khi `NOT_FOUND` dứt khoát, checkout còn hiệu lực và tất cả lượt giữ cần thiết vẫn còn. Dùng đúng provider key của attempt. Ghi kết quả lookup một lần trước khi retry, rồi áp dụng kết quả trả về từ lần retry. Nếu không retry, áp dụng kết quả lookup một lần. `UNKNOWN` hoặc `PENDING` tiếp tục đối soát trong khi lượt giữ còn hiệu lực.
4. Khi đơn đang chờ đạt hạn, `expireCheckout(orderId, at)` giải phóng lượng còn giữ một lần, mở lại giỏ với các dòng cũ khi đơn sở hữu khóa ở thời điểm bắt đầu giải phóng, và giữ đơn ở `PENDING_REVIEW`. Lần quét lặp lại giữ trạng thái giỏ hiện hành. Kết quả thanh toán về muộn được lưu để xử lý thủ công. Chỉ xác nhận khi bằng chứng đúng và các lượt giữ còn hiệu lực. Đơn đã xác nhận giữ nguyên lượt giữ đã cam kết.

### Nghiệm thu UC04

| Tình huống | Kết quả |
| --- | --- |
| Tài khoản không `ACTIVE` hoặc giỏ thuộc người khác | Không tạo đơn, giữ tồn hay gọi gateway. |
| Cùng khóa/nội dung gửi đồng thời | Một đơn theo constraint, replay trả đơn đã lưu. |
| Cùng khóa và nội dung khác | 409, đơn trước không bị sửa. |
| Replay sau khi giỏ đã trống hoặc thay đổi | So lại theo phiên bản fingerprint của đơn đã lưu. Replay khớp trả đơn cũ. |
| Một dòng hết tồn hoặc giữ tồn lỗi | Rollback dữ liệu mới, chưa gọi gateway. |
| Hai đơn cạnh tranh lượng tồn cuối | Tổng lượng giữ hợp lệ không vượt tồn, kiểm tra trên PostgreSQL. |
| Thay tên/địa chỉ sau khi checkout | Đơn tải lại vẫn có thông tin người nhận lúc mua. |
| Gateway báo chờ hoặc timeout | Đúng `PENDING_PAYMENT` hoặc `PENDING_REVIEW` và đúng attempt được lookup. |
| Decline bị gửi lại | Giải phóng phần còn giữ một lần, giữ dòng cũ và mở lại giỏ. |
| Xác nhận lặp hoặc bằng chứng lệch attempt/số tiền | Chỉ áp chuyển trạng thái hợp lệ. Bằng chứng lệch không xác nhận đơn. |
| Dừng tiến trình ngay sau commit hoặc sau khi provider nhận yêu cầu | SD09 phục hồi theo attempt đã commit. Chỉ `NOT_FOUND` dứt khoát mở nhánh retry khi đủ điều kiện. |
| Thanh toán thành công tại hoặc sau hạn | Lưu quan sát đúng attempt và giữ `PENDING_REVIEW`. Giỏ đã mở lại vẫn giữ các dòng cũ. |
| Decline cũ đến khi giỏ đã bị khóa bởi checkout mới | Ghi quan sát cho attempt cũ. Khóa và dòng hàng của checkout mới giữ nguyên. |

Nguồn [Report](reference/TechZone_Report.docx), mục 2.4.1, 4.4.2.3, 4.4.2.4, 4.4.2.6 và 4.4.5. [Hình 5 — Activity](diagrams/Fig-05-UC04-Checkout-Activity.png) · [Hình 16 — SD03](diagrams/Fig-16-SD03-Checkout-Reservation.png) · [Hình 17 — SD04](diagrams/Fig-17-SD04-Payment-Outcomes.png) · [Hình 22 — SD09](diagrams/Fig-22-SD09-Checkout-Reconciliation.png).

## UC12

**Gợi ý phụ kiện tương thích.** Lấy quy tắc đã phê duyệt cho SKU chính, tải variant phù hợp và kiểm tra tồn có thể bán. Ranking và fallback chỉ sắp thứ tự ứng viên đã lọc.

DEMO bật xếp hạng E5 qua bean riêng `uc12RecommendationIndex` và contract `VectorIndex.nearestWithin`; cosine chỉ tính cho các ID đủ điều kiện trước top-K, không quyết định tương thích. Thành công trả `RANKING` và phiên bản model/revision; lỗi trả `RULES_FALLBACK` với phiên bản null, tắt tính năng hoặc tập rỗng trả `RULES`. [Cấu hình và ranh giới AI](AI_DESIGN.md#4-uc12-và-bằng-chứng).

**Nghiệm thu.** Phụ kiện chưa duyệt, không tương thích hoặc hết tồn không xuất hiện dù ranking cho điểm cao hoặc gặp lỗi. Tập đủ điều kiện rỗng trả danh sách rỗng. Chạy được luồng dựa trên cặp đã duyệt trước khi bật ranking.

API công khai gọi `recommend(primaryVariantId, limit)` và đường đọc catalog. Với `context=cart`, backend xác thực owner, tìm giỏ hiện tại theo principal và gọi overload có `cartId`. SKU chính phải có trong giỏ đã xác minh. Hai nhánh yêu cầu SKU chính có sản phẩm cha đang hoạt động. Phụ kiện gợi ý cũng phải có sản phẩm cha hoạt động và tồn bán được dương. [Hình 7D — Activity](diagrams/Fig-07D-UC12-Recommendation.png) · [Hình 15 — SD02](diagrams/Fig-15-SD02-Recommendations.png).

`CompatibilityRule.hasVerifiedTechnicalEvidence` áp chính sách theo `rule_type`; chỉ thông số có attestation khớp giá trị/đơn vị/nguồn/thời điểm mới được xét. Quy tắc lạ, bằng chứng thiếu hoặc trùng khóa không được gợi ý. Quy tắc duyệt cặp vẫn bắt buộc, không tự tạo cặp từ việc khớp thông số.

| Loại quy tắc | Bằng chứng bắt buộc đã xác minh |
| --- | --- |
| `HID`, `HID_BLUETOOTH` | `BLUETOOTH` của thiết bị chính có phiên bản hợp lệ; `CONNECTOR` của phụ kiện có Bluetooth |
| `USB_C_PD` | `PORTS` thiết bị chính có USB-C và Power Delivery; `CONNECTOR` phụ kiện là USB-C; `POWER_DELIVERY` phụ kiện dương, đơn vị W |
| `USB_C_DATA` | `USB_DATA_CONNECTOR` chính là USB-C; phụ kiện subtype Cable có `CABLE_CONNECTORS=USB-C - USB-C` và `DATA_TRANSFER_SUPPORTED=Có`. Không yêu cầu hoặc suy ra Power Delivery/xuất hình |
| `USB_C_BASIC_CHARGER` | Chính là Smartphone với `CONNECTOR` USB-C; phụ kiện subtype Charger có đầu ra USB-C, `BASIC_OUTPUT_VOLTAGE=5` V và `POWER_DELIVERY` dương theo W. Chỉ kết luận sạc cơ bản; không cam kết tốc độ sạc nhanh tối đa |
| `USB_C_DOCK` | Như `USB_C_PD`, thêm DisplayPort trong `PORTS` thiết bị chính |
| `USB_C_CHARGER` | `CONNECTOR` thiết bị chính và `OUTPUT_CONNECTOR` hoặc `CONNECTOR` phụ kiện là USB-C; `CHARGING_WIRED` chính và `POWER_DELIVERY` phụ kiện dương theo W, công suất phụ kiện đủ mức yêu cầu đã duyệt |
| `MODEL_FIT` | `DEVICE_MODEL` chính khớp chính xác `SUPPORTED_MODEL` phụ kiện; không dùng metadata `MODEL` |

Trong ngữ cảnh giỏ, loại phụ kiện có bất kỳ cặp từ chối với món đang có trong giỏ. Sau ranking, tải lại giỏ, kiểm SKU chính còn thuộc giỏ và kiểm lại bằng chứng/tồn/quy tắc. Ranking bị tắt hoặc lỗi cả bước đọc phiên bản model đều trở về thứ tự rule ổn định. UI chống phản hồi gợi ý cũ khi đổi SKU và chỉ gửi một lần khi bấm liên tiếp nút thêm; giỏ khóa không cho thêm.

UC12 public trả danh sách rỗng khi chưa có cặp đủ điều kiện; UI chi tiết ẩn cả khối gợi ý rỗng, hiện lại khi chuyển sang SKU có gợi ý. Ngữ cảnh giỏ vẫn hiển thị thông báo khi tập đủ điều kiện rỗng. Các API lỗi vẫn hiển thị lỗi để khách biết cần thử lại. Độ phủ DEMO được kiểm riêng: mọi SKU Computer/Smartphone có ít nhất hai phụ kiện; không ép gợi ý cho màn hình/phụ kiện khi catalog không có món bổ sung được đối chiếu.

Mỗi item UC12 có `productId` và `image` (nullable) để hiển thị ảnh và mở chi tiết đúng `variantId`. `CatalogDisplayReader.readImages` lấy metadata qua kho ảnh hiện hành, giữ kiểm quyền theo môi trường và SHA-256; thiếu/không hợp lệ trả `image=null`, không lấy `product.image_url` cũ. Metadata ảnh giữ `variantId`, `imageUrl`, `sha256`, `sourceUrl`, `license`, `licenseUrl`, `attribution`. Ảnh và tên gợi ý ở cả chi tiết/giỏ mở khung chi tiết hiện có, chọn đúng SKU và cuộn lên đầu; thao tác xem không sửa giỏ. Bảng chi tiết/so sánh không hiển thị badge xác minh; API và điều kiện UC12 vẫn giữ nguyên cờ/bằng chứng kỹ thuật.

Với thông số từ TGDD, feed fixture hoặc TechAPI lịch sử, timestamp cũ chỉ được coi là bằng chứng khi có `technical_spec_verification` khớp nội dung hiện hành. Quy trình xác minh kiểm tra TECHNICIAN/STORE_MANAGER ACTIVE và lưu thời điểm máy chủ. Attribution hoặc CC BY-SA không tự thỏa điều kiện xác minh. SKU còn chờ duyệt thương mại hoặc synthetic ở production bị loại khỏi catalog/giỏ/checkout/index. [Quy trình và nghiệm thu](CATALOG_GOVERNANCE.md).

8B.2 giữ thông số chưa xác minh ở trạng thái đó; metadata nguồn, giấy phép, MODEL và danh sách tùy chọn dung lượng không làm bằng chứng kỹ thuật của SKU. UC02 vẫn hiển thị các giá trị nguồn có sẵn, có cờ `verified`, và trả “Chưa rõ”/`known=false` cho ô thiếu hoặc rỗng. Không suy ra compatibility từ SKU hoặc ảnh. Watch, Renewed/Used chưa có policy, cấu hình thiếu, đổi model/category đều đi REVIEW. Ảnh được duyệt quyền riêng, chỉ dùng làm đại diện; image index loại dữ liệu chưa có quyền hoặc file mất/hỏng. [Chi tiết 8B.2](CATALOG_GOVERNANCE.md).

## API hiện hành

Voice và image API đã triển khai: [AI_DESIGN.md](AI_DESIGN.md#7-api-trạng-thái-và-nghiệm-thu), [SD10](AI_DESIGN.md), [SD11](AI_DESIGN.md). UI đầy đủ đã nghiệm thu trong [FRONTEND_INTEGRATION.md](TESTING.md).

| Endpoint | Controller | Hợp đồng từ Bảng 24 |
| --- | --- | --- |
| `GET /api/storefront/config` | `StorefrontController.config` | Cấu hình public của UI, OIDC/mode/payment methods; không secret. |
| `GET /api/storefront/readiness` | `StorefrontController.readiness` | READY/DEGRADED và số variant đủ gate. |
| `POST /api/account/bootstrap` | `AccountController.bootstrap` | JWT đã xác thực; ánh xạ principal thành customer local, không tin identity client. |
| `GET /api/products` | `SearchController.searchProducts` | Query, filters, page và page size. Lọc trước khi phân trang. Trả trang đủ điều kiện hoặc trang rỗng. |
| `POST /api/products/search/voice/transcriptions` | `VoiceSearchController.transcribe` | Multipart audio tối đa 10 MiB/30 s thực, trả editable Transcription + requiresConfirmation. 400/413/415/422/503 theo lỗi; không tự search. Xác nhận xong GET cùng text và filter cho cùng kết quả nhập tay. |
| `POST /api/products/search/image` | `ImageSearchController.search` | PNG/JPEG ≤8 MiB/20M pixels; image embedding thật, fresh gate/all hard filters, Product groups với SKU options; stable sort/page, total NULL. No-match 200 khác unavailable 503; không suy cấu hình từ ảnh. |
| `GET /api/products/{productId}` | `SearchController.getProduct` | Trả sản phẩm hoạt động, SKU và thông số. 404 nếu thiếu hoặc không hoạt động. |
| `GET /api/products/compare` | `SearchController.compareProducts` | Nhận tham số `variantId` lặp. Giữ thứ tự SKU. 400 nếu lựa chọn không hợp lệ, 404 nếu SKU không khả dụng. |
| `GET /api/products/variants/{primaryVariantId}/recommendations` | `RecommendationController.getRecommendations` | SKU chính đang hoạt động, `limit` tùy chọn. 400 cho tham số sai, 404 nếu SKU không khả dụng. Với `context=personalized`, yêu cầu principal ACTIVE; với `context=cart`, yêu cầu xác thực và SKU chính trong giỏ hiện tại. Kết quả hợp lệ không có phụ kiện trả 200 với danh sách rỗng. |
| `GET /api/cart` | `CartController.getCurrentCart` | Backend lấy giỏ hiện tại theo principal đã xác thực. Trả giỏ, dòng hàng, subtotal và trạng thái. |
| `POST /api/cart/items` | `CartController.addCurrentItem` | Variant và số lượng dương. Kiểm tra tồn và trả giỏ cập nhật. |
| `PATCH /api/cart/items/{variantId}` | `CartController.changeCurrentQuantity` | Đổi số lượng một dòng. 409 khi đang checkout. |
| `DELETE /api/cart/items/{variantId}` | `CartController.removeCurrentItem` | Xóa variant khỏi giỏ của chủ. 409 khi đang checkout. |
| `POST /api/checkout` | `CheckoutController.checkout` | Contact, tên người nhận, method, expected total, `Idempotency-Key`. HTTP trả `OrderView`, 202 nếu chờ hoặc 409 nếu xung đột. |
| `GET /api/orders/{orderId}` | `CheckoutController.viewOrder` | Trả đơn của khách đã xác thực. 404 nếu không tồn tại hoặc không thuộc khách đó. |

Nguồn [Report](reference/TechZone_Report.docx), mục 4.4.5. [Hình 4 — Use Case](diagrams/Fig-04-Use-Cases.png) · [Hình 23 — Implementation Contracts](diagrams/Fig-23-Implementation-Contracts.png).

## Kiểm tra nghiệp vụ và phục hồi

- Checkout phải có shippingContact, recipientName, paymentMethod và expectedTotal; nested phoneNumber/addressLine/countryCode/displayName bắt buộc, không null hoặc blank. HTTP 400 trước khi phát sinh order/payment/reservation.
- UC08 và UC12 chặn cặp có bất kỳ rule từ chối, kể cả true/false xung đột; chỉ được mở lại sau khi giải quyết dữ liệu rule.
- Payment SUCCESS và retry NOT_FOUND phải kiểm tra deadline sau đủ khóa. Test giữ lần lượt order/cart/reservation/balance vượt hạn; không xác nhận, không gọi lại provider khi hết hạn, không ghi notification.
- SD09 tự chạy theo scheduler bounded batch và cô lập lỗi từng đơn. Test ba tiến trình: commit pending rồi dừng cưỡng bức; restart đối soát/giải phóng hết hạn/lưu retry notification; restart tiếp gửi thành công và không lặp.
- FR12: chỉ gửi confirmation sau commit CONFIRMED; rollback không tạo outbox, replay không thêm hàng, lỗi được lưu và retry với cùng delivery key. Adapter test không phải dịch vụ email production.
- Technical spec verified phải có key kỹ thuật hợp lệ, giá trị và source không blank, timestamp và attestation hợp lệ. Spec feed cần biên bản khớp giá trị/unit/source hiện hành. Domain, API, UC12 và TEXT dùng cùng điều kiện. Known không đồng nghĩa verified.
- Hai preview đồng thời cùng source/hash/version nhận cùng batchId; không catch duplicate rồi query trong transaction aborted. Subtype thuộc tính riêng round-trip qua catalog/cart/order.



## Giao diện

Bootstrap gọi API thật; giọng nói yêu cầu xác nhận, ảnh giữ credit/SKU options; cart queue và identity guard ngăn response cũ. Checkout giữ key/payload qua reload và poll trạng thái thực.

## Validation và consistency

- Giá min/max: không âm, biểu diễn chính xác `numeric(19,2)` (tối đa17chữ phần nguyên/2chữ thập phân). Numeric literal tối đa64ký tự, precision/absolute scale trước chuẩn hóa tối đa32; không clamp/round/bỏ filter. Số0 với exponent cực lớn cũng400. Technical minimum theo `numeric(19,6)`; RAM/STORAGE chuẩn hóa GB có tối đa3chữ thập phân, tối đa1.000.000.000GB, TB=1000GB. Exponent không được chấp nhận cho cú pháp capacity có đơn vị. Keyword/hybrid/image dùng cùng policy; capacity hay min numeric sai400 trước encoder/JDBC.
- Required text dùng Unicode whitespace gồm NBSP/NEL/BOM; country kiểm `[A-Za-z]{2}` trước uppercase. Nested DTO/API/domain/UI cùng điều kiện; input sai400, không order/payment/reservation.
- New checkout yêu cầu email profile hợp lệ theo policy ASCII có local part≤64, total≤254, domain≥2label hợp lệ; không DNS lookup/không tự trim hoặc đổi email. Thiếu/sai trả400 với detail yêu cầu confirmation email trước tạo đơn/giữ tồn. Matching replay kiểm fingerprint trước precondition mới và không bị chặn bởi thay đổi profile sau commit.
- Nonlocking OrderRepository aggregate load dùng transaction read-only REPEATABLE_READ ngắn khi không có transaction; tham gia transaction ghi sẵn có để giữ read-your-writes. `viewOrder` có REQUIRES_NEW read-only REPEATABLE_READ, kết thúc trước gateway. Không giữ snapshot/lock qua gateway/AI.
- Initial/replay/GET continuation đều tra cứu read-only saved provider key/method, có expiry và pre/post full-lock deadline checks. Lookup không initiate/renew/charge, không thay payment/order state; thiếu/lỗi/hết hạn trả null+RECONCILING để UI theo dõi SD09. GET không tự thực hiện thanh toán. Provider chưa hỗ trợ có default null an toàn.
- Scheduler SD09 quét ID trước hydrate và nâng cursor trước per-order reconcile; một aggregate lịch sử hỏng không chặn các đơn sau. Không tự sửa shipping snapshot hỏng; lưu log ID/loại lỗi để xử lý dữ liệu có review.
- Outbox `FAILED/INVALID_RECIPIENT` là terminal cho tự động dispatch. Migration mới xử lý PENDING thiếu/blank recipient, dispatcher xử lý format sai khác; không thay recipient lịch sử theo profile mới. Lỗi provider tạm thời vẫn PENDING/retry và delivery key cũ. Recovery chỉ do operator có review: kiểm đích hợp lệ/đồng ý, sửa đúng row và requeue PENDING với nguyên delivery_key, sent_at NULL; không requeue SENT và không generate key mới. Không có API recovery/email provider production mới.

Database cũ áp [migration FPA](migrations/20261126_final_project_remediation.sql) **sau** backend baseline. SQL canonical khởi tạo database mới đã có FAILED; vẫn có thể áp migration lặp lại. Chỉ migrate database được quản lý và được phê duyệt.

### UC12 collaborative và phạm vi FR06

FR06 được triển khai ở phần đồng ý và ghi tương tác cho UC12: `InteractionController → InteractionUseCase → DiscoveryRepository`. `GET/PUT /api/personalization/preferences` lấy owner từ principal JWT; PUT nhận `{enabled: true|false}`. `POST /api/personalization/views` nhận `{variantId, eventKey: UUID}`; loại VIEW cố định. API không nhận customerId, điểm, loại PURCHASE hoặc lịch sử người khác. Thiếu xác thực 401, principal không phải khách ACTIVE 403; dữ liệu sai 400, SKU không khả dụng 404. Cá nhân hóa không mở rộng use case ngoài phạm vi.

`context=personalized` yêu cầu principal và áp lịch sử của chính khách; `context=cart` dùng owner giỏ đã xác minh. `context=public` luôn chung, kể cả gửi JWT. DTO bổ sung `personalized` và `personalizationSource=NONE|LIVE|DEMO_SYNTHETIC`; chiến lược `HYBRID` khi cả E5/CF thành công, `COLLABORATIVE` khi chỉ CF có điểm dương. Không đủ dữ liệu, tắt/thu hồi đồng ý hoặc CF lỗi giữ E5/rule baseline. E5 lỗi nhưng CF hợp lệ vẫn trả COLLABORATIVE; cả hai lỗi giữ RULES_FALLBACK. Không trả profile/ID/lịch sử của người khác.

Profile mới mặc định tắt; bật ghi consented_at, tắt xóa event PERSONALIZATION. VIEW được dedupe bằng UUID theo khách và cooldown 60 giây/SKU; cùng khóa khác nội dung trả 400. Thêm giỏ chỉ ghi ADD_TO_CART sau commit bằng transaction riêng; lỗi telemetry không làm rollback giỏ. PURCHASE không có endpoint: đọc từ sales_order CONFIRMED sau consent. Mỗi user/item dùng trọng số lớn nhất (VIEW=1, ADD_TO_CART=3, PURCHASE=5), không tăng điểm do refresh hoặc spam số lần. Chỉ đọc 90 ngày gần nhất, tối đa 500 event + 1000 dòng đơn/người, rút còn 100 item; tối đa 200 peer ACTIVE có consent LIVE và 100 item/peer. Sắp xếp chọn peer theo updated_at rồi customer_id; không tuyên bố đây là mô hình học toàn bộ cộng đồng.

Cosine item-based tính trên các peer độc lập, bỏ self-pair, cần ít nhất ba peer có cả hai item. Điểm ứng viên là tổng similarity nhân affinity lịch sử đích. Hợp nhất thứ hạng dương CF với toàn bộ thứ hạng E5 đủ điều kiện bằng RRF60, trọng số bằng nhau, tie theo variantId, rồi mới cắt limit. Kiểm lại consent và rule/evidence/tồn/giỏ sau tính điểm. Điểm CF không tạo ứng viên, xác minh thông số hoặc thay quy tắc tương thích.

Migration `20261204_uc12_user_collaborative.sql` thêm personalization_profile (shared PK customer) và interaction_event.event_key; unique key theo customer và chỉ mục lịch sử. Profile purpose LIVE/SYNTHETIC_TEST tách biệt; demo cohort chỉ được dùng khi cả profile Spring và catalog_environment thuộc TEST/DEMO. Cohort JSON riêng được ghim SHA-256; 24 actor giả lập không tạo app_user/đơn/stock. Tài khoản `demo-cf@techzone.invalid` được tạo qua Keycloak Admin REST nếu thiếu; bootstrap phiên bản riêng chỉ seed một lần, giữ consent khi restart. Không thay business-seed, snapshot, review manifest hoặc journal lịch sử.
