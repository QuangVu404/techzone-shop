# Activity Diagram TechZone

Phạm vi coding có tám sơ đồ hoạt động chỉnh sửa được trong `docs/reference/vpp/TechZone_Design_ORM.vpp`. Mục 2.5 của report có thêm hai sơ đồ con của UC01 cho giọng nói và ảnh. Hậu điều kiện và nhánh thoát ở mục 2.5.9. SD14 của UC02 nằm trong mục 4.4.2.7. Đối chiếu quy tắc xác định đơn khóa giỏ ở [kiến trúc](ARCHITECTURE.md#xác-định-đơn-đang-khóa-giỏ).

| Luồng | Activity Diagram | Đặc tả |
| --- | --- | --- |
| UC01 | [Hình 6 — Tìm và lọc sản phẩm](diagrams/Fig-06-UC01-Catalogue-Activity.png) | [Đặc tả](USE_CASES.md#uc01) |
| UC01 · Giọng nói | [Hình 6A — Nhập bằng giọng nói](diagrams/Fig-06A-UC01-Voice-Activity.png) | [Đặc tả](AI_DESIGN.md#5-uc01-tìm-kiếm-bằng-giọng-nói) |
| UC01 · Ảnh | [Hình 6B — Nhập bằng ảnh](diagrams/Fig-06B-UC01-Image-Activity.png) | [Đặc tả](AI_DESIGN.md#6-uc01-tìm-kiếm-bằng-ảnh) |
| UC02 | [Hình 7A — So sánh biến thể](diagrams/Fig-07A-UC02-Compare.png) | [Đặc tả](USE_CASES.md#uc02) |
| UC03 | [Hình 7 — Quản lý giỏ hàng](diagrams/Fig-07-UC03-Cart-Activity.png) | [Đặc tả](USE_CASES.md#uc03) |
| UC04 | [Hình 5 — Checkout](diagrams/Fig-05-UC04-Checkout-Activity.png) | [Đặc tả](USE_CASES.md#uc04) |
| UC08 | [Hình 7B — Kiểm tra giỏ và tồn](diagrams/Fig-07B-UC08-Cart-Validation.png) | [Đặc tả](USE_CASES.md#sd03--tạo-đơn-và-giữ-tồn) |
| UC09 | [Hình 7C — Xử lý thanh toán](diagrams/Fig-07C-UC09-Payment.png) | [Đặc tả](USE_CASES.md#sd04--áp-dụng-kết-quả-thanh-toán) |
| SD09 | [Hình 7E — Đối soát checkout](diagrams/Fig-07E-SD09-Reconciliation.png) | [Đặc tả](USE_CASES.md#sd09--đối-soát) |
| UC12 | [Hình 7D — Gợi ý phụ kiện tương thích](diagrams/Fig-07D-UC12-Recommendation.png) | [Đặc tả](USE_CASES.md#uc12) |

UC08 và UC09 là các luồng con của checkout. SD09 là luồng đối soát, có thể chạy sau lượt gọi checkout ban đầu.

ASR/SD10 trả transcript để xác nhận; image/SD11 áp licensed index và mọi hard filter. UI đã gọi API, xem [thiết kế AI](AI_DESIGN.md).

UC12 hiện hành đọc cùng [sequence E5 trong tập đủ điều kiện](diagrams/UC12-Eligible-Ranking-Sequence.mmd): lọc rule/evidence/tồn/giỏ trước cosine, kiểm snapshot trước/sau encoder và kiểm lại eligibility sau ranking. Lỗi model/index quay về rule; không dùng similarity làm bằng chứng tương thích.

Nhánh cá nhân hóa đọc thêm [sequence collaborative](diagrams/UC12-Collaborative-Sequence.mmd): xác thực owner và consent, tính CF trong tập phụ kiện đã đủ điều kiện, hợp nhất với E5 bằng RRF60 rồi kiểm lại consent/eligibility. Public, ít dữ liệu hoặc thu hồi consent dùng E5/rule baseline; chi tiết tại [UC12 collaborative](USE_CASES.md#uc12-collaborative-và-phạm-vi-fr06).

PNG UC12 và SD02 đã được xuất lại từ model hiện tại; hình nhúng trong Word dùng cùng bytes. Xem thêm [contract collaborative](diagrams/Fig-31-UC12-Collaborative-Contracts.png), [ERD consent/tương tác](diagrams/Fig-12D-UC12-Consent-Interaction-ERD.png) và [quy trình đồng bộ ảnh](VPP_CODE_MAP.md#đồng-bộ-png-và-hình-nhúng-trong-word).

## Use case ngoài phạm vi coding

UC05–UC07, UC10–UC11 và UC13–UC18 dừng ở [Use Case Diagram](diagrams/Fig-04-Use-Cases.png) và Bảng 6 trong [report](reference/TechZone_Report.docx).


## Luồng triển khai bổ sung

Đọc SD01 cùng [Hybrid](diagrams/UC01-Hybrid-Sequence.mmd), SD03/SD04/SD09 cùng [checkout consistency](diagrams/FPA-Checkout-Sequence.mmd) và [adapter local](diagrams/Demo-Local-Sequence.mmd). Scheduler bounded batch là tác nhân SD09; FR12 outbox gửi sau commit. Rule true/false xung đột bị chặn; chờ khóa vượt deadline đi nhánh hết hạn.
