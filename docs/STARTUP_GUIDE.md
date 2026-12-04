# Khởi động và vận hành

## Chuẩn bị

Python 3.11 trên PATH; Docker Desktop/Engine với Linux containers và Compose v2 đang hoạt động. Lần đầu cần mạng tải image/dependency/model. Khuyến nghị khoảng 12 GiB RAM cho Docker; đây không phải cam kết capacity. Không cần JDK/Maven/AI venv trên host để chạy ứng dụng.

Tại gốc source chạy `.\start.ps1` hoặc `./start.sh`. Nếu policy Windows chặn: `powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1`. Không cần đổi execution policy toàn máy. Launcher không yêu cầu `.env` hoặc credential provider.

Trình tự: kiểm Docker/ownership/cổng → build image thay đổi → tải và kiểm SHA model còn thiếu → PostgreSQL/schema/migration → Keycloak và ba worker → import/catalog enrichment/quyền ảnh → check hoặc rebuild vector → Spring → readiness. Revision và SHA ở [model-lock](../tools/startup/model-lock.json).

Mở http://localhost:8080/. `demo1@techzone.invalid` hoặc `demo2@techzone.invalid`, mật khẩu `DemoTechZone2026!`. Có thể đăng ký local với email đúng cú pháp. Keycloak ở http://localhost:8081/; secret quản trị tại `out/demo/settings.json`, không chia sẻ file này.

## Vòng đời

| Windows | Linux/macOS | Tác dụng |
| --- | --- | --- |
| `.\start.ps1` | `./start.sh` | Khởi động/phục hồi, không reset giỏ/đơn/tồn |
| `.\start.ps1 -Action status` | `./start.sh status` | READY/DEGRADED/FAILED/STOPPED |
| `.\start.ps1 -Action inbox` | `./start.sh inbox` | Đọc notification sau checkout |
| `.\start.ps1 -Action stop` | `./start.sh stop` | Dừng đúng container của stack, giữ dữ liệu |

`READY` exit0; `DEGRADED` exit2; lỗi exit1. `doctor` kiểm readiness; `configure` giải thích cấu hình tự sinh. Lần cài mới có thể chọn `-HttpPort`/`-AuthPort` hoặc `--http-port`/`--auth-port`; lần sau giữ cấu hình đã lưu. Không khởi động trùng hay tự kill ứng dụng đang chiếm cổng.

State/log tại `out/demo/`, model tại `out/models/`. Hai volume `techzone-demo-postgres-data`, `techzone-demo-runtime-data` giữ DB/index/inbox. Image `techzone-main-*:local` vẫn là tag được Compose hiện tại sử dụng. Không xóa vì tên tag cũ.

Trong Docker Desktop, giữ stack **`techzone-demo`**: `app`, `postgres`, `keycloak`, `text`, `voice`, `image` chạy và healthy. `state-init` khởi tạo quyền thư mục một lần, `Exited (0)` là bình thường. Launcher tự quản lý thứ tự khởi động; không cần bật từng container.

Xem log: `docker compose --env-file out/demo/runtime.env -p techzone-demo logs --tail 100 app`. Thay `app` bằng `text`, `voice`, `image`, `postgres` hoặc `keycloak` nếu cần. Không xuất nội dung runtime.env ra báo cáo.

## Database và catalog

Khi cần tạo lại Java từ VPP, dùng **Instant Generator GUI** với cấu hình đã lưu, hoặc lệnh `--mode implementation`, theo [hướng dẫn sinh Java đầy đủ](VPP_CODE_MAP.md#xuất-lại-java). Cả hai sinh được khi `src/main/java` trống, gồm bootstrap và helper; wrapper bổ sung kiểm hash/JDK21 trước khi ghi. Sau đó khởi động bằng launcher như bình thường. Startup không tự sinh lại hoặc ghi đè Java. `pom.xml`, resources và cấu hình dự án vẫn cần được giữ.

Launcher chỉ dùng DB marker DEMO riêng và migration journal có hash. Database mới nạp [SQL chuẩn](reference/TechZone_PostgreSQL.sql); database cũ áp các migration theo thứ tự tên trong [migrations](migrations/), kiểm checksum và journal. Không áp lại seed theo cách reset tồn. DB cũ thiếu journal/khác marker bị từ chối; cần review trước khi nhận quản lý.

`.gitattributes` ghim đúng bytes của snapshot/fixture, seed, review manifest và migration qua Windows/Linux checkout. Một số manifest và migration lịch sử giữ CRLF theo journal đã áp dụng; file mới/canonical SQL dùng LF. Không đổi hash lịch sử hoặc chạy lại migration để chữa lỗi xuống dòng; chỉ khôi phục đúng bytes đã ghi nhận sau khi kiểm hash. Canonical SQL có thể được đồng bộ theo thiết kế mới; database hiện hữu chỉ thay đổi qua migration mới, không nạp lại canonical SQL.

DEMO bật xếp hạng phụ kiện bằng E5 (`techzone.recommendation.ranking-enabled=true`). Launcher kiểm/build artifact TEXT như trước; bean UC12 riêng chỉ xếp hạng trong tập phụ kiện đã qua rule/evidence/tồn. Khi model/index lỗi, API dùng `RULES_FALLBACK` và vẫn giữ kiểm tra tương thích. Không cần model hoặc provider bổ sung.

Catalog cố định ở `data/catalog/`, dữ liệu trình diễn/rights ở `data/demo/`, corpus ở `docs/evaluation/`. Launcher import/replay lần đầu rồi bổ sung đúng manifest pinned; không crawl lại Internet mỗi lần start. Chi tiết [catalog](CATALOG_GOVERNANCE.md).

CLI dùng cùng stack đã xác minh:

```sh
python tools/primary.py catalog --command refresh-index
python tools/primary.py catalog --command check-text-vectors
python tools/primary.py catalog --command check-image-vectors
python tools/primary.py catalog --command build-text-vectors
python tools/primary.py catalog --command build-image-vectors
```

Rebuild ghi nguyên tử, giữ bản trước khi lỗi. Startup tự kiểm và chỉ build khi cần; không phải chạy tay các lệnh trên trong Quick Start.

## Xử lý lỗi và trình diễn

- Port conflict: giải phóng đúng ứng dụng hoặc chọn cổng khác khi cài mới; không global prune.
- Download/SHA lỗi: kiểm mạng/đĩa/log, chạy lại; không tải lại model hợp lệ.
- AI worker lỗi: xem log và RAM. E5 lỗi fallback keyword; ASR/image lỗi giữ tìm văn bản. Index stale/missing được launcher kiểm/rebuild.
- Seed/hash conflict: không sửa journal để ép import; review thay đổi dữ liệu/migration. Không xóa volume để che lỗi.
- UC12: toàn bộ 150 SKU máy tính/điện thoại có cặp được review; thử Asus Vivobook, Dell 15, SingPC, MacBook Neo/Air hoặc bất kỳ điện thoại. Gợi ý phân biệt cáp dữ liệu, Bluetooth và sạc điện thoại cơ bản; không tự cam kết xuất hình, sạc laptop hoặc tốc độ sạc nhanh. Review v1/v2 được áp nối tiếp với journal độc lập, giữ dữ liệu mua hàng.
- Checkout: dùng một trong ba phương thức local; chờ SD09 vài giây, order CONFIRMED rồi FR12 vào inbox. Không chuyển tiền thật hoặc cần email provider.
- Giữ lại private recovery data/cấu hình của volume cũ trong `out/retained-data/`; chúng không tham gia startup.

Để kiểm thử mà không tiêu hao tồn trên demo hiện tại, dùng source/DB độc lập theo [TESTING](TESTING.md). POSIX dùng chung driver, nhưng không coi kiểm thử Windows là bằng chứng đã nghiệm thu macOS/Linux.

## Dọn artifact và container cũ

Giữ toàn bộ code sinh mã VP: các script `tools/TechZone_*`, `tools/JavaContractInventory.java`, `tools/codegen/`, `tools/vp-templates/`, test liên quan và VPP chuẩn. `tools/vp-templates/java` là bộ template cũ được giữ để đối chiếu; GUI hiện dùng `tools/codegen/java-implementation`.

Chỉ dọn output có thể sinh lại và container TEST đã dừng sau khi kiểm đúng ownership. Giữ `out/demo`, `out/models`, mọi volume DB, private recovery state, snapshot/approval/identity và bằng chứng nghiệm thu. Không global Docker prune và không xóa dữ liệu development/production. Backup VPP đã chuyển vào `out/codegen/recovery/cleanup-20261204/vpp-backups/`; khóa/backup VP được `.gitignore` bỏ qua, không coi là code bàn giao. Không xóa khóa của phiên VP đang mở.

Chi tiết lượt dọn, khôi phục template và kiểm chứng nằm trong `out/reports/cleanup-20261204/`. Đơn/giỏ/tồn DEMO và 166 Java unit được giữ nguyên; 37 test tooling và readiness 292 SKU đạt sau dọn.

## Demo gợi ý collaborative

Đăng nhập `demo-cf@techzone.invalid` / `DemoTechZone2026!`, tìm SKU `TZ-CMP-563446DE22`, mở **Xem chi tiết**. Khối **Phụ kiện tương thích · Dành cho bạn** hiển thị ảnh và ưu tiên bàn phím Logitech `TZ-KEY-E3788E1F91`; bấm ảnh/tên để mở đúng SKU. Đối chiếu bằng cửa sổ ẩn danh: cùng tập phụ kiện đủ điều kiện, thứ tự E5 khác. Tài khoản này đã bật cá nhân hóa và có một tương tác mô phỏng; 24 hồ sơ cộng đồng là dữ liệu mô phỏng DEMO, không phải khách hàng/đơn mua thật.

Trong **Tài khoản**, bật/tắt **Gợi ý dành cho bạn**. Tài khoản thường mặc định tắt. Khi bật, chỉ dùng tương tác và đơn CONFIRMED từ sau lần đồng ý trong 90 ngày. Tắt xóa lịch sử tương tác dùng cho gợi ý; bật lại không khôi phục lịch sử cũ. Khi ít dữ liệu hoặc không đủ ba người hỗ trợ một cặp sản phẩm, hệ thống dùng E5/quy tắc. Khởi động lại giữ lựa chọn này, không tự seed lại.
