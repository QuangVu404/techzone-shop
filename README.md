# Chạy và demo TechZone Shop

## Chuẩn bị

- Cài **Python 3.11** và **Docker Desktop/Engine có Compose v2**.
- Mở Docker Desktop, chọn **Linux containers**, chờ Engine hoạt động. Khuyến nghị cấp Docker khoảng **12 GiB RAM**.
- Lần đầu cần Internet để tải image và model. JDK, Maven và AI dependencies chạy trong Docker.

## Khởi động

Mở terminal tại thư mục gốc dự án.

**Windows (PowerShell):**

```powershell
.\start.ps1
```

Nếu PowerShell chặn script:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
```

**Linux/macOS:**

```sh
./start.sh
```

Chờ launcher báo **READY**, rồi mở **http://localhost:8080/**. Lần đầu launcher tự chuẩn bị database, catalog, model và chỉ mục; các lần sau giữ dữ liệu đã có.

Trong **Docker Desktop → Containers → techzone-demo**, sáu service **app, postgres, keycloak, text, voice, image** cần chạy và healthy. **state-init** chạy khởi tạo một lần rồi **Exited (0)** là bình thường. Không cần bật từng container bằng tay.

## Tài khoản demo

Các tài khoản dùng chung mật khẩu **`DemoTechZone2026!`**. Đăng nhập qua **Tài khoản → Đăng nhập / Đăng ký**.

| Tài khoản | Mục đích |
| --- | --- |
| `demo1@techzone.invalid`, `demo2@techzone.invalid` | Tìm kiếm, so sánh, giỏ hàng và thanh toán |
| `demo-cf@techzone.invalid` | Demo gợi ý cá nhân hóa collaborative |

## Các bước demo

1. **Tìm kiếm:** nhập tên sản phẩm, thử bộ lọc, sắp xếp và chuyển trang. Chuyển sang **Giọng nói** để ghi âm/tải audio, sửa và xác nhận bản chép lời; hoặc **Hình ảnh** để tải ảnh sản phẩm tìm tương tự.
2. **Chi tiết và so sánh:** mở **Xem chi tiết**, xem thông số; chọn hai SKU rồi mở so sánh. Trong **Phụ kiện tương thích**, bấm ảnh/tên phụ kiện để mở thông tin sản phẩm đó.
3. **Giỏ hàng:** đăng nhập tài khoản thường, thêm sản phẩm/phụ kiện, đổi số lượng và kiểm tra tổng tiền.
4. **Thanh toán:** điền thông tin nhận hàng, thử thẻ, chuyển khoản hoặc ví điện tử. Đây là thanh toán mô phỏng local, không chuyển tiền thật. Chờ đơn chuyển sang **CONFIRMED**, xem trong **Đơn hàng** và kiểm tra inbox bằng lệnh bên dưới. Đặt hàng sẽ trừ tồn DEMO.
5. **Collaborative AI:** đăng nhập `demo-cf@techzone.invalid`, tìm SKU **`TZ-CMP-563446DE22`**, mở chi tiết và xem **Phụ kiện tương thích · Dành cho bạn**. Với dữ liệu demo ban đầu, bàn phím Logitech **`TZ-KEY-E3788E1F91`** được ưu tiên. Mở cửa sổ ẩn danh để đối chiếu thứ tự gợi ý công khai. Lịch sử collaborative là dữ liệu mô phỏng.

Trong **Tài khoản**, có thể bật/tắt **Gợi ý dành cho bạn**. Tắt sẽ xóa lịch sử tương tác dùng để cá nhân hóa; bật lại bắt đầu với ít dữ liệu và có thể dùng gợi ý E5/quy tắc. Khởi động lại giữ lựa chọn đã lưu.

## Kiểm tra, inbox và dừng

| Thao tác | Windows | Linux/macOS |
| --- | --- | --- |
| Trạng thái | `.\start.ps1 -Action status` | `./start.sh status` |
| Xem thông báo đơn | `.\start.ps1 -Action inbox` | `./start.sh inbox` |
| Dừng dự án | `.\start.ps1 -Action stop` | `./start.sh stop` |

Dừng vẫn giữ database và đơn/giỏ hiện có. Chạy lại bằng lệnh khởi động ở trên. Nếu trình duyệt giữ giao diện cũ, nhấn **Ctrl + F5**.
