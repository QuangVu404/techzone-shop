# Thiết kế và vận hành AI

## 1. Ranh giới

UC01 có text, voice và image; UC12 chỉ gợi ý phụ kiện đã qua rule/evidence kỹ thuật. Similarity không xác minh thông số hoặc compatibility. Giữ [phân tích chính](reference/TechZone_Report.docx), [Activity](ACTIVITY_MAP.md), [VPP](VPP_CODE_MAP.md). Worker local không giữ transaction DB và không tự sửa catalog/giá/tồn.

## 2. UC01 tìm kiếm bằng văn bản

`GET /api/products → SearchController.searchProducts → SearchUseCase.executePage`. `CatalogIndexAdapter` xuất TEXT/IMAGE manifest, không phải vector. `VectorIndex`/`LocalTextVectorIndex` dùng file index riêng scoped theo DB/môi trường.

Model `intfloat/multilingual-e5-small`, revision `fd1525a9fd15316a2d503bf26ab031a61d056e98`: CPU, 384 chiều, query/passage prefix, mean pooling, L2, 512 token. Phù hợp tiếng Việt và tài nguyên local. Cấu hình recipe `e5-mean-l2-512-v1`, cosine0.82, candidate100, RRF60. BGE trong phân tích là lựa chọn nghiên cứu, không phải model runtime.

Embedding chỉ tên/hãng/model/category và technical allowlist có nhãn verified/unverified. Không embed giá, tồn, compatibility, metadata vận hành hoặc provenance. Candidate keyword và semantic được gộp theo variantId; đọc catalog live, áp active/commercial gate và toàn bộ hard filters trước rank/page. Exact SKU trước, RRF rồi ID ổn định. Capped candidate pool trả total=null; UI dùng hasMore. Non-relevance dùng keyword count/page. Missing/stale/corrupt/model mismatch/timeout fallback nguyên request về keyword.

## 3. Index và cấu hình

Model, revision, file SHA và recipe ghim tại [model-lock](../tools/startup/model-lock.json); dependency riêng trong `tools/semantic/requirements.txt`, `tools/voice/requirements.txt`, `tools/image/requirements.txt`. Không tải revision mới tự động.

Index chứa model/runtime/tokenizer fingerprint, version, recipe, manifest checksum, catalog snapshot và DB/environment scope; freshness trước/sau encode, TTL24h. CLI `build-text-vectors` refresh TEXT trước build; `build-image-vectors` refresh IMAGE. Publish nguyên tử, lỗi giữ bản trước. Không sửa JSON/vector tay. Startup tự check/build khi cần qua [driver](../tools/primary.py).

E5 cache query-vector RAM capacity128/TTL60s, capacity0 để tắt. Cache không giữ kết quả/catalog; index thay đổi vẫn áp snapshot/current catalog checks. Các biến cấu hình thực ở `compose.yaml` và `src/main/resources/application*.yml`; dùng launcher để giữ scope/endpoint đúng.

## 4. UC12 và bằng chứng

Chỉ xếp hạng phụ kiện thuộc tập đủ rule/evidence, commercial gate và tồn hợp lệ. Có rule từ chối thì chặn dù tồn tại rule duyệt. Known khác verified; source/collected_at/ảnh/model không thay thế attestation. Không dùng text/image similarity làm điều kiện tương thích.

Chính sách bằng chứng theo từng `rule_type` nằm trong `CompatibilityRule`, xem bảng [UC12](USE_CASES.md#uc12). Không dùng một thông số đã xác minh bất kỳ để thay cho bằng chứng Bluetooth/USB-C/công suất/model fit. Tải lại giỏ và tập đủ điều kiện sau ranking; chặn cả xung đột phụ kiện với món khác trong giỏ.

DEMO bật `techzone.recommendation.ranking-enabled=true`: `RankingAdapter` nhận bean riêng `uc12RecommendationIndex`, dùng E5 pretrained và artifact TEXT đã kiểm hash/model/scope/TTL. `VectorIndex.nearestWithin(query, eligibleIds, limit)` lọc vector theo toàn bộ tập đủ điều kiện **trước** cosine/top-K, không lấy top-K toàn catalog rồi lọc. Không áp ngưỡng retrieval 0.82 của UC01 vì tương thích đã được rule xác định; cosine chỉ sắp thứ tự, tie theo variantId. Query gồm tên SKU chính, fact được xác minh và tối đa 8 tên sản phẩm trong giỏ, giới hạn 4000 ký tự; không gửi giá/tồn hoặc thông tin khách hàng. Encoder chạy ngoài transaction DB; snapshot được kiểm trước/sau encode, eligibility được kiểm lại sau ranking.

Kết quả thành công trả `strategy=RANKING`, `modelVersion` chứa tên/revision E5 và recipe `eligible-cosine-v1`. Nếu index thiếu/hỏng/cũ, sai fingerprint, thiếu vector ứng viên hoặc encoder lỗi thì trả `RULES_FALLBACK`, `modelVersion=null`; giữ tập rule hiện hành và thứ tự ổn định. Tắt ranking trả `RULES`; tập rỗng cũng trả `RULES` và không gọi encoder. E5 không thêm bảng hoặc suy luận compatibility từ embedding; phần collaborative có profile/event contract dưới đây. NFR02 ≤200 ms chưa được coi là đạt chỉ vì đã có ranking; cần đo riêng trên môi trường và workload đại diện.


### UC12 collaborative và phạm vi FR06

FR06 được triển khai ở phần đồng ý và ghi tương tác cho UC12: `InteractionController → InteractionUseCase → DiscoveryRepository`. `GET/PUT /api/personalization/preferences` lấy owner từ principal JWT; PUT nhận `{enabled: true|false}`. `POST /api/personalization/views` nhận `{variantId, eventKey: UUID}`; loại VIEW cố định. API không nhận customerId, điểm, loại PURCHASE hoặc lịch sử người khác. Thiếu xác thực 401, principal không phải khách ACTIVE 403; dữ liệu sai 400, SKU không khả dụng 404. Cá nhân hóa không mở rộng use case ngoài phạm vi.

`context=personalized` yêu cầu principal và áp lịch sử của chính khách; `context=cart` dùng owner giỏ đã xác minh. `context=public` luôn chung, kể cả gửi JWT. DTO bổ sung `personalized` và `personalizationSource=NONE|LIVE|DEMO_SYNTHETIC`; chiến lược `HYBRID` khi cả E5/CF thành công, `COLLABORATIVE` khi chỉ CF có điểm dương. Không đủ dữ liệu, tắt/thu hồi đồng ý hoặc CF lỗi giữ E5/rule baseline. E5 lỗi nhưng CF hợp lệ vẫn trả COLLABORATIVE; cả hai lỗi giữ RULES_FALLBACK. Không trả profile/ID/lịch sử của người khác.

Profile mới mặc định tắt; bật ghi consented_at, tắt xóa event PERSONALIZATION. VIEW được dedupe bằng UUID theo khách và cooldown 60 giây/SKU; cùng khóa khác nội dung trả 400. Thêm giỏ chỉ ghi ADD_TO_CART sau commit bằng transaction riêng; lỗi telemetry không làm rollback giỏ. PURCHASE không có endpoint: đọc từ sales_order CONFIRMED sau consent. Mỗi user/item dùng trọng số lớn nhất (VIEW=1, ADD_TO_CART=3, PURCHASE=5), không tăng điểm do refresh hoặc spam số lần. Chỉ đọc 90 ngày gần nhất, tối đa 500 event + 1000 dòng đơn/người, rút còn 100 item; tối đa 200 peer ACTIVE có consent LIVE và 100 item/peer. Sắp xếp chọn peer theo updated_at rồi customer_id; không tuyên bố đây là mô hình học toàn bộ cộng đồng.

Cosine item-based tính trên các peer độc lập, bỏ self-pair, cần ít nhất ba peer có cả hai item. Điểm ứng viên là tổng similarity nhân affinity lịch sử đích. Hợp nhất thứ hạng dương CF với toàn bộ thứ hạng E5 đủ điều kiện bằng RRF60, trọng số bằng nhau, tie theo variantId, rồi mới cắt limit. Kiểm lại consent và rule/evidence/tồn/giỏ sau tính điểm. Điểm CF không tạo ứng viên, xác minh thông số hoặc thay quy tắc tương thích.

Migration `20261204_uc12_user_collaborative.sql` thêm personalization_profile (shared PK customer) và interaction_event.event_key; unique key theo customer và chỉ mục lịch sử. Profile purpose LIVE/SYNTHETIC_TEST tách biệt; demo cohort chỉ được dùng khi cả profile Spring và catalog_environment thuộc TEST/DEMO. Cohort JSON riêng được ghim SHA-256; 24 actor giả lập không tạo app_user/đơn/stock. Tài khoản `demo-cf@techzone.invalid` được tạo qua Keycloak Admin REST nếu thiếu; bootstrap phiên bản riêng chỉ seed một lần, giữ consent khi restart. Không thay business-seed, snapshot, review manifest hoặc journal lịch sử.

## 5. UC01 tìm kiếm bằng giọng nói

`SpeechRecognizer`/`LocalWhisperRecognizer` → `tools/voice/asr_server.py`: model `Systran/faster-whisper-small`, revision `536b0662742c02347bc0e980a01041f333bce120`, CPU int8, tiếng Việt, beam5/VAD. Recipe `vi-int8-beam5-vad-v1`; không fine-tune/hotword tự sửa nội dung.

`POST /api/products/search/voice/transcriptions` nhận multipart audio, kiểm bytes thật ≤10MiB và duration≤30s, media thật, empty/no-speech, deadline và cleanup. Trả transcript chỉnh sửa được + metadata/requiresConfirmation; người dùng xác nhận rồi GET UC01 với bộ lọc hiện tại. Không tự chuyển RAM/giá đọc trong audio thành filter. Permission denied/ASR unavailable cho tiếp tục nhập text; không lưu raw audio/transcript vào catalog/log.

## 6. UC01 tìm kiếm bằng ảnh

`ImageEncoder`/`ImageVectorIndex` riêng → `tools/image/model_server.py`: `google/siglip-base-patch16-224`, revision `7fd15f0689c79d79e38b1c2e2e2370a7bf2761ed`, CPU, recipe `siglip-exif-white-rgb-bicubic224-l2-v1`. Threshold0.675; catalog/query dùng cùng EXIF/RGB/resize/L2 preprocessing.

`POST /api/products/search/image`: PNG/JPEG thật ≤8MiB/20M pixels → encode → index độc lập → live catalog/all hard filters → gộp Product, SKU options → stable sort/page; total=null. Giữ imageCredit/source/license và configurationEvidence=false khi ảnh model dùng chung SKU. Không suy RAM/STORAGE/CPU/compatibility từ pixels. Query không fetch URL, persist hoặc log ảnh thô; mọi nhánh dọn temp. Model/index missing/corrupt/stale/timeout trả503, khác no-match200. Text vẫn dùng được.

## 7. API trạng thái và nghiệm thu

Validation400, quá dung lượng413, media không hỗ trợ415, no-speech422, service unavailable503 theo controller. DTO/HTTP chi tiết ở [USE_CASES](USE_CASES.md). Transport bounded RAM, đóng file trước async send để tránh rò temp khi503 sớm.

Corpus/nhãn/license được giữ tại `docs/evaluation/`: semantic queries, voice WAV/reference (người thật và tổng hợp tách nhãn), image corpus/calibration/test. Công cụ tái lập: `tools/semantic/build_eval_dataset.py`, `calibrate_threshold.py`, `evaluate_search.py`; `tools/voice/prepare_evaluation.py`, `evaluate_voice.py`, `smoke_voice.py`; `tools/image/prepare_corpus.py`, `evaluate_image.py`, `smoke_image.py`. Dùng `--help` để chỉ định manifest/index/endpoint/output; ghi kết quả mới vào `out/reports/`.

Tách calibration và test trước đo, không tune trên test. Đo P@K/R@K/MRR/NDCG, no-match, WER/CER/entity/retrieval accuracy và latency theo modality. Dataset demo nhỏ, nhãn cấu hình và workload CPU local không chứng minh chất lượng/capacity production. Báo cáo giai đoạn đã loại theo yêu cầu; không dùng số đo lịch sử thay chạy mới. Xem [TESTING](TESTING.md).
