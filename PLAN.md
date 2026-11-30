# insta-clone — Instagram clone, trọng tâm là Direct Message

Ngày lập: 2026-11-28. Cập nhật: 2026-11-30. Ngôn ngữ: Java 25 (LTS), Spring Boot 4.2.

Ba nguyên tắc của plan này:

1. **Không có giải pháp tốt nhất, chỉ có đánh đổi mình chấp nhận.** Mỗi quyết định ghi: được gì, mất gì, khi nào đổi.
2. **Kiến trúc suy ra từ tham số tải.** Chọn một bậc tải mục tiêu, tính ra con số, rồi mới chọn thành phần.
3. **Chống làm quá tay.** Một thành phần chỉ được thêm khi chỉ ra được con số tải hoặc kịch bản lỗi buộc phải có nó.
   Nếu lý do thật là "muốn học", ghi đúng là muốn học.

## 1. Mục tiêu và phạm vi

- Thiết kế một hệ thống nhắn tin kiểu Instagram Direct cho bậc tải L (mục 2), có lý do bằng con số cho từng thành phần. Đây là phần ghi vào CV.
- Dựng phần lõi chạy thật với **đủ stack của bậc L** (Java/Spring, Kafka, ScyllaDB, PostgreSQL, Valkey, WebSocket), mỗi thành phần ở **quy mô bậc S**: một node, không nhân bản.
- Đo năng lực từng đơn vị (một gateway, một partition) và kiểm chứng không mất, không trùng tin khi tắt node.
- Demo trên GKE, tạo theo nhu cầu bằng Terraform và xoá ngay sau khi dùng (mục 5.8).
- Không dựng hệ thống ở đúng quy mô bậc L: chi phí khoảng ₫475 triệu/tháng ở tháng đầu (mục 5.2). Khoảng cách giữa "thiết kế cho" và "đã đo" phải ghi rõ ở mọi nơi.
- Một người làm trọn vòng đời: ý tưởng và spec, plan, implement, testing, deployment, monitoring. Mỗi khâu để lại thứ kiểm chứng được trong repo (mục 8).

| Nhóm | Làm | Không làm |
|---|---|---|
| Phần Instagram tối thiểu | Đăng ký, đăng nhập, hồ sơ, follow | Feed, story, reels, explore, like, comment |
| Direct Message, phần lõi | Chat 1-1, lịch sử, nhiều gateway, nối lại không thiếu tin | |
| Direct Message, sau lõi | Nhóm (tối đa 100 người), inbox, đã xem, đang gõ, đang hoạt động, reaction, thu hồi, trả lời, ảnh, tin nhắn chờ, thông báo offline | Gọi thoại/video, mã hoá đầu cuối, tìm kiếm tin nhắn, tin tự huỷ |
| Frontend | Lấy giao diện từ một repo Instagram clone mã nguồn mở có giấy phép cho phép, sửa phần Direct Message, ghi rõ nguồn | Tự viết giao diện từ đầu |

Follow là thứ duy nhất DM cần từ phần Instagram (phân biệt inbox với tin nhắn chờ).
Feed và story là bài toán khác (fan-out timeline), làm thêm chỉ chia đôi thời gian.

## 2. Tham số tải

Với hệ thống chat, sáu tham số quyết định kiến trúc: số kết nối đồng thời, số tin mỗi giây lúc đỉnh,
số người nhận trung bình mỗi tin, tỉ lệ đọc so với ghi, dung lượng tăng mỗi ngày, và tốc độ nối lại khi một gateway chết.

### 2.1 Bậc tải và kiến trúc vừa đủ cho từng bậc

Tính với cùng giả định: 10% người dùng ngày online lúc đỉnh, 20 tin mỗi người mỗi ngày, đỉnh gấp 4 trung bình, 500 byte mỗi tin đã lưu.

| Bậc | Người dùng ngày | Kết nối đỉnh | Tin/giây đỉnh | Dung lượng/năm | Kiến trúc vừa đủ |
|---|---|---|---|---|---|
| S | 10.000 | 1.000 | 10 | 36 GB | Một ứng dụng Spring Boot + PostgreSQL. Phân phối tin trong bộ nhớ. Không Kafka, không Valkey |
| M | 500.000 | 50.000 | 460 | 1,8 TB | Hai gateway (vì sẵn sàng, chưa vì tải) + PostgreSQL chia bảng theo thời gian + Valkey pub/sub. Chưa cần Kafka, chưa cần wide-column |
| **L** | **10 triệu** | **1 triệu** | **10.000** | **36 TB** | **Plan này** |
| XL | 100 triệu | 10 triệu | 93.000 | 365 TB | Nhiều vùng, hộp thư sự kiện theo người dùng, tầng định tuyến riêng, lưu trữ phân tầng. Ngoài phạm vi |

Bảng này là câu trả lời cho "có làm quá tay không": ở bậc S và M, plan này là quá tay. Nó chỉ hợp lý từ bậc L.

### 2.2 Bậc mục tiêu: L

Chọn L vì đây là bậc nhỏ nhất mà hai thứ khó nhất bị con số ép phải có, không phải do sở thích:
một gateway không giữ nổi 1 triệu kết nối, và một máy PostgreSQL không chứa nổi 36 TB mỗi năm.

Giả định (tự đặt, không phải số liệu thật của Instagram):

| Tham số | Giá trị |
|---|---|
| Người dùng ngày | 10 triệu |
| Kết nối đồng thời lúc đỉnh | 1 triệu (10%) |
| Tin mỗi người mỗi ngày | 20 |
| Hệ số đỉnh | 4 lần trung bình |
| Cơ cấu thread | 90% tin trong chat 1-1; 10% trong nhóm, trung bình 10 người |
| Kích thước một tin đã lưu | 500 byte |
| Số thread mỗi người | 50 |
| Mở inbox | 10 lần mỗi người mỗi ngày |

### 2.3 Con số suy ra

| Đại lượng | Cách tính | Kết quả |
|---|---|---|
| Tin mỗi ngày | 10 triệu × 20 | 200 triệu |
| Tin/giây | 200 triệu ÷ 86.400; đỉnh × 4 | 2.300 trung bình, khoảng 10.000 lúc đỉnh |
| Thành viên mỗi tin | 0,9 × 2 + 0,1 × 10 | 2,8 |
| Lượt đẩy và lượt ghi inbox lúc đỉnh | 10.000 × 2,8 | 28.000/giây mỗi loại |
| Lượt ghi ScyllaDB lúc đỉnh | 10.000 tin + 28.000 inbox | 38.000/giây |
| Băng thông qua Kafka | 10.000 × 500 byte | 5 MB/giây |
| Dung lượng tin nhắn | 200 triệu × 500 byte | 100 GB/ngày, 36 TB/năm; nhân bản 3 thành 110 TB/năm trước nén |
| Đọc inbox lúc đỉnh | 100 triệu/ngày, đỉnh × 4 | 4.600/giây |
| Nối lại khi một gateway chết | 50.000 kết nối rải trong 30 giây | 1.700 lượt/giây |
| Lệnh Valkey lúc đỉnh | chống trùng 10.000 + tra gateway 28.000 + bộ đếm 28.000 + publish 28.000 + heartbeat 66.000 + cache thành viên 10.000 | khoảng 170.000/giây |
| Bộ nhớ khoá chống trùng | 10.000/giây × 900 giây × 150 byte | 1,4 GB (nếu giữ 24 giờ: 30 GB) |
| Dòng thành viên trong PostgreSQL | 10 triệu × 50 | 500 triệu |

### 2.4 Quy mô từng thành phần ở bậc L

| Thành phần | Con số quyết định | Quy mô |
|---|---|---|
| `gateway` | 1 triệu kết nối ÷ 50.000 mỗi máy (giả định, phải đo) | 20, cộng dự phòng thành 25 |
| Kafka | 5 MB/giây là rất nhỏ | 3 broker vì cần nhân bản, không vì thông lượng |
| Partition của `dm.messages` | 10.000 tin/giây ÷ năng lực một partition (giả định 300 tin/giây, phải đo) × 2 | 64 |
| `worker` | Theo số partition | Tăng giảm tự do, tối đa 64 |
| ScyllaDB | 38.000 ghi/giây và 110 TB/năm | Dung lượng quyết định số node, không phải số lượt ghi |
| Valkey | 170.000 lệnh/giây, vài GB | Vượt mức an toàn của một node: chia shard hoặc tách theo vai trò |
| PostgreSQL | 500 triệu dòng, ít ghi | Một primary và một replica |

### 2.5 Thành phần nào bị con số ép, thành phần nào là lựa chọn

| Thành phần | Bị ép bởi | Kết luận |
|---|---|---|
| Tách `gateway` khỏi `worker` | 25 máy giữ kết nối scale theo người online; worker scale theo số tin | Cần |
| Bảng tra gateway + pub/sub | Có hơn một gateway | Cần |
| Kho wide-column | 36 TB/năm và 38.000 ghi/giây | Cần |
| Valkey | Bảng tra 1 triệu kết nối, đọc 28.000 lần/giây | Cần |
| PostgreSQL | Ràng buộc duy nhất và transaction cho user, thread | Cần; rẻ |
| Bộ đếm phát hiện tin lỡ | Pub/sub không bền (mục 4.6) | Cần, hệ quả của một lựa chọn khác |
| Kafka | **Không bị ép bởi thông lượng.** Chọn vì giữ thứ tự theo thread, chạy lại được, tách độ trễ gửi khỏi database | Lựa chọn; ghi trực tiếp database rồi publish cũng chạy được ở bậc L |
| Xử lý song song theo thread trong một partition | Chỉ khi đo thấy một partition dưới 300 tin/giây | Chưa làm; đo trước |
| Heartbeat gộp theo gateway | Chỉ khi 66.000 lệnh/giây thành nút cổ chai của Valkey | Chưa làm; dùng cách đơn giản trước |
| Share groups + dead-letter cho thông báo | Không; consumer group thường cũng đủ | Muốn học; để sau lõi |
| Kubernetes + Gateway API | Vận hành 25 gateway ở bậc L. Bản demo bậc S không cần | Lựa chọn, giai đoạn 7. Lý do thật: muốn học và vì CV |
| Terraform | Không tải nào ép. Tạo và xoá cụm demo bằng một lệnh, để không trả tiền khi không dùng | Lựa chọn, giai đoạn 7 |
| Trace OpenTelemetry | Không | Để sau lõi. Metric thì cần ngay để đo |
| Số thứ tự liên tục theo thread | Không; bộ đếm theo người dùng rẻ hơn | Không làm |
| Flink, ZooKeeper, gRPC nội bộ, Elasticsearch, consistent hashing | Không | Không dùng |

## 3. Kiến trúc

```mermaid
flowchart LR
    C[Client: web React] -- HTTPS --> API[api: HTTP, stateless]
    C -- WebSocket --> GW[gateway x N: giữ kết nối]
    API --> PG[(PostgreSQL: user, follow, thread, thành viên)]
    API --> SC[(ScyllaDB: tin nhắn, inbox)]
    GW -- produce, key = thread_id --> K[[Kafka: dm.messages]]
    K --> W[worker: ghi + phân phối]
    W --> SC
    W -- tra gateway, tăng bộ đếm --> V[(Valkey)]
    W -- publish kênh gw:id --> V
    V --> GW
    W -. tin hỏng .-> DLQ[[Kafka: dm.messages.dlq]]
    W -. sau lõi: người nhận offline .-> N[[Kafka: dm.notifications]]
```

| Ứng dụng | Trạng thái | Việc | Scale theo |
|---|---|---|---|
| `api` | Stateless | Đăng nhập, follow, tạo thread, đọc inbox và lịch sử | Số request |
| `gateway` | Giữ WebSocket | Nhận tin gửi lên, đẩy tin xuống, heartbeat | Số kết nối |
| `worker` | Stateless | Đọc Kafka: gán ID, chống trùng, ghi ScyllaDB, phân phối | Số tin |

### Luồng gửi một tin

1. Client tạo `client_msg_id` (UUID), gửi qua WebSocket.
2. Gateway kiểm tra người gửi là thành viên thread (cache trong Valkey), rồi produce vào `dm.messages`, key là `thread_id`.
3. Kafka xác nhận (`acks=all`) thì gateway trả `accepted` kèm `client_msg_id`. Lúc này client coi là đã gửi.
4. Worker đọc bản ghi, suy ra `message_id` từ chính bản ghi Kafka (mục 4.3), kiểm tra trùng, ghi ScyllaDB, cập nhật inbox từng thành viên.
5. Worker commit offset sau khi bước 4 xong.
6. Với từng thành viên, kể cả người gửi: worker tăng bộ đếm của người đó, tra gateway, publish vào kênh `gw:{gateway_id}`.
7. Gateway đẩy tin xuống. Người gửi nhận lại chính tin của mình, có cả `client_msg_id` và `message_id`, và dùng nó để chốt ID.

## 4. Quyết định kiến trúc

### 4.1 Ba ứng dụng trong một repo

- **Phương án khác:** một ứng dụng duy nhất (đủ cho bậc S và M); microservice theo từng domain.
- **Được:** hai phần scale theo hai tham số khác nhau được tách riêng, mà một người vẫn làm nổi.
- **Mất:** ranh giới giữa các package giữ bằng kỷ luật, không bằng mạng.
- **Đổi khi:** một phần cần đội riêng hoặc chu kỳ deploy riêng.

### 4.2 Trả `accepted` khi Kafka nhận, chưa chờ ghi database

- **Phương án khác:**
  - Ghi ScyllaDB xong mới trả: đọc lại được ngay, nhưng độ trễ gửi phụ thuộc database.
  - Ghi database rồi publish: không cần Kafka, nhưng hỏng giữa hai bước thì tin có trong database mà không ai nhận.
  - Outbox + CDC: đúng đắn, thêm một hệ thống.
- **Được:** một lần ghi bền duy nhất; database chậm thì tin dồn trong Kafka chứ người dùng vẫn gửi được.
- **Mất:** có một khoảng ngắn tin đã `accepted` nhưng chưa có trong lịch sử; client chưa có `message_id` cho tới khi nhận lại tin ở bước 7.
- **Đổi khi:** cần đọc lại ngay sau khi ghi từ thiết bị thứ hai.

### 4.3 Thứ tự và ID: lấy từ bản ghi Kafka

- **Cách làm:** key Kafka là `thread_id`, nên một thread nằm trọn một partition. Topic dùng `LogAppendTime`.
  `message_id` = thời điểm broker ghi (mili giây, 41 bit) + số partition (10 bit) + 12 bit thấp của offset.
- **Phương án khác:**
  - Worker tự sinh Snowflake ID: phải cấp số định danh cho từng worker, và đồng hồ lệch giữa hai worker làm sai thứ tự sau khi partition đổi chủ.
  - Client sinh UUIDv7: đồng hồ client sai thì tin nhảy lung tung.
  - Bộ đếm tuần tự theo thread trong database: thứ tự chặt nhất, mỗi tin thêm một lần đọc-ghi có khoá.
- **Được:** cùng một bản ghi Kafka luôn ra cùng một ID, nên Kafka giao lại thì chỉ ghi đè đúng dòng cũ. Không cần cấp định danh worker.
- **Mất:** thứ tự là thứ tự broker nhận, không phải thứ tự người dùng bấm; broker đổi leader mà đồng hồ lùi thì vài tin sát nhau có thể đảo chỗ.
  Tăng số partition làm thread chuyển partition, thứ tự của tin đang bay không còn đảm bảo.
- **Đổi khi:** có thread hàng chục nghìn người, một partition không gánh nổi.

### 4.4 Chống trùng: hai nguồn, hai cơ chế

| Nguồn trùng | Cơ chế |
|---|---|
| Kafka giao lại sau khi worker chết | ID suy ra từ bản ghi (mục 4.3): ghi lại là ghi đè |
| Client gửi lại vì không nhận được `accepted` | Worker `SET dedupe:{thread}:{client_msg_id} <message_id> NX GET`, hạn 15 phút. Khoá đã có với ID khác thì bỏ qua ghi, chỉ đẩy lại tin cũ cho người gửi |

- **Vì sao 15 phút:** ở bậc L, giữ 24 giờ tốn 30 GB bộ nhớ; 15 phút tốn 1,4 GB và vẫn phủ hết các lần gửi lại do rớt mạng.
- **Phương án khác:** lightweight transaction của ScyllaDB: không phụ thuộc Valkey, chậm hơn nhiều lần cho mỗi tin.
- **Mất:** client gửi lại sau 15 phút, hoặc đúng lúc Valkey mất dữ liệu, sẽ sinh tin trùng.
- **Đổi khi:** tin nhắn mang giá trị tiền bạc.

### 4.5 Định tuyến tới gateway: bảng tra trong Valkey + pub/sub

- **Cách làm:** khi nối, gateway ghi `conn:{user_id}` chứa các gateway đang giữ kết nối của người đó, hạn 90 giây, gia hạn mỗi 30 giây theo heartbeat.
  Worker publish vào kênh `gw:{gateway_id}`. Gateway chết thì các khoá của nó tự hết hạn.
- **Phương án khác:**
  - Consistent hashing người dùng vào gateway: không cần bảng tra, nhưng load balancer phải hiểu hash và thêm bớt gateway làm một phần người dùng phải nối lại.
  - Mọi gateway đọc mọi tin rồi tự lọc: đơn giản nhất; ở bậc L mỗi gateway phải xử lý 28.000 lượt/giây mà chỉ 1/25 là của nó.
  - Một topic Kafka cho mỗi gateway: bền, nhưng phải quản lý topic theo vòng đời gateway.
  - Một khoá sống cho cả gateway thay vì gia hạn từng người: giảm 66.000 lệnh/giây xuống gần 0, đổi lại phải tự dọn khoá của gateway đã chết.
- **Được:** load balancer nào cũng dùng được; gateway chết không cần dọn dẹp.
- **Mất:** heartbeat chiếm 66.000 trong 170.000 lệnh/giây của Valkey ở bậc L; pub/sub không bền.
- **Đổi khi:** Valkey thành nút cổ chai, lúc đó chuyển sang khoá sống theo gateway.

### 4.6 Phát hiện tin bị lỡ: bộ đếm theo người dùng

- **Vấn đề:** pub/sub của Valkey không bền và `message_id` không liên tục, nên client đang nối mà lỡ một tin đẩy thì không tự biết.
- **Cách làm:** mỗi lần đẩy cho một người, worker `INCR useq:{user_id}` và gửi kèm giá trị đó. Client thấy số nhảy cóc thì đồng bộ lại.
  Heartbeat mỗi 30 giây trả về giá trị hiện tại, nên tin cuối cùng bị lỡ cũng lộ ra trong 30 giây.
- **Phương án khác:**
  - Số thứ tự liên tục theo thread lưu trong database: chính xác, nhưng cần một nơi ghi duy nhất cho mỗi thread và cơ chế chặn worker cũ ghi đè.
  - Client hỏi lại inbox mỗi phút: không cần gì thêm, nhưng ở bậc L là 16.700 request/giây, gấp gần 4 lần lượng đọc inbox thật.
- **Được:** một lệnh Valkey cho mỗi lượt đẩy. Bộ đếm sai hoặc mất chỉ gây một lần đồng bộ thừa, không làm hỏng dữ liệu.
- **Mất:** phát hiện chậm tối đa 30 giây; bộ đếm chỉ nói "có thiếu", không nói thiếu gì.

### 4.7 Đồng bộ lại: con trỏ theo từng thread

- **Cách làm:** khi nối lại hoặc khi bộ đếm báo thiếu, client đọc inbox để biết thread nào có tin mới hơn con trỏ của mình, rồi lấy phần thiếu.
- **Phương án khác:** hộp thư sự kiện theo người dùng (theo hiểu biết của mình là hướng của hệ Iris ở Meta): một con trỏ cho mọi sự kiện, nhưng mỗi tin ghi thêm một bản cho mỗi thành viên, tức 28.000 ghi/giây nữa ở bậc L.
- **Mất:** nối lại tốn nhiều request hơn. Một gateway chết sinh 1.700 lượt đọc inbox/giây, nên client phải nối lại với độ trễ ngẫu nhiên.
- **Đổi khi:** lên bậc XL, hoặc cần đồng bộ nhiều thiết bị chính xác từng sự kiện.

### 4.8 Lỗi trong worker: ghi bền thì chặn, đẩy realtime thì bỏ qua

| Loại lỗi | Xử lý | Lý do |
|---|---|---|
| Bản ghi hỏng, không bao giờ xử lý được | Chuyển sang `dm.messages.dlq`, commit, đi tiếp | Một tin hỏng không được chặn cả partition |
| ScyllaDB tạm lỗi | Thử lại có giãn cách, partition dừng | Giữ thứ tự; tin dồn trong Kafka là cơ chế giảm tải |
| Valkey chậm hoặc lỗi khi phân phối | Có timeout, bỏ qua | Tin đã bền; client tự lấy lại qua mục 4.6 và 4.7 |

- **Mất:** ScyllaDB lỗi kéo dài thì mọi thread trong partition đó trễ theo.

### 4.9 Quyền và phiên trên kết nối dài

- **Thành viên thread:** cache trong Valkey, hạn 60 giây; `api` xoá khoá ngay khi thành viên thay đổi.
  Mất: nếu lệnh xoá thất bại, người vừa bị xoá khỏi nhóm còn nhận tin tối đa 60 giây. PostgreSQL chết thì sau 60 giây việc gửi cũng dừng.
- **JWT hết hạn giữa kết nối:** gateway nhớ thời điểm hết hạn của token; client gửi token mới trước hạn, không thì gateway đóng kết nối.

### 4.10 Trạng thái tạm không đi qua Kafka và database

- Đang gõ, đang hoạt động: khoá có hạn sống trong Valkey + pub/sub. Mất cũng không sao; không có lịch sử.

### 4.11 Chưa đọc: so sánh hai con trỏ, không dùng bộ đếm

- **Cách làm:** thread chưa đọc khi `last_message_id` lớn hơn `last_read_message_id` trong dòng inbox.
- **Mất:** không có con số "còn 7 tin chưa đọc" cho từng thread, chỉ có đã đọc hay chưa.
- **Được:** không cần đọc-rồi-ghi hay cột counter cho 28.000 lượt cập nhật inbox mỗi giây.

## 5. Nhìn từ các góc khác

Góc tải đã nằm ở mục 2. Còn sáu góc.

### 5.1 Khi một thành phần chết

| Thành phần | Hậu quả | Nhờ đâu |
|---|---|---|
| Một gateway | 50.000 người rớt, nối lại gateway khác; không mất tin | Khoá tự hết hạn; đồng bộ theo con trỏ; nối lại có độ trễ ngẫu nhiên |
| Một worker | Partition chuyển cho worker khác; tin đang dở được giao lại | Commit sau khi ghi; ID suy ra từ bản ghi |
| Valkey | Không đẩy realtime, không chống trùng; gửi vẫn bền, đọc vẫn được | Valkey không giữ thứ gì không dựng lại được |
| Kafka | Không gửi được tin mới; client giữ và gửi lại. Đọc lịch sử vẫn chạy | Nhân bản 3 ở bậc L |
| ScyllaDB | Gửi vẫn được `accepted`, tin dồn trong Kafka; không đọc được lịch sử | Mục 4.2 và 4.8 |
| PostgreSQL | Không đăng nhập, không tạo thread; sau 60 giây không gửi được | Mục 4.9 |

### 5.2 Chi phí và giấy phép

- **Giấy phép ScyllaDB không phủ bậc L.** Bản miễn phí giới hạn 10 TB; với 300 GB/ngày sau nhân bản, giới hạn đó hết trong khoảng 33 ngày.
  Ở bậc L phải trả tiền hoặc dùng Cassandra. Bản dựng trên laptop thì nằm trong giới hạn.
- **Dung lượng tăng tuyến tính mãi mãi** vì không xoá tin cũ. Đây là khoản lớn nhất và là lý do bậc XL cần lưu trữ phân tầng.
- **Ước lượng tiền ở bậc L** (giá on-demand ở Singapore `asia-southeast1`, tra qua Cloud Billing Catalog API ngày 30/11/2026; quy đổi 1 USD ≈ ₫25.970):

  | Thành phần | Giả định | $/tháng |
  |---|---|---|
  | Gateway | 25 × `n2d-standard-4` | 3.805 |
  | Worker | 16 × `n2d-standard-2`, mỗi worker 4 partition | 1.217 |
  | API | 6 × `n2d-standard-2` | 457 |
  | Kafka managed | 6 vCPU, 24 GiB, nhân bản sang 2 zone | 840 |
  | Valkey | 3 shard, mỗi shard 1 bản sao, node `standard-small` | 770 |
  | PostgreSQL | Cloud SQL HA 4 vCPU, 16 GB, cộng 1 read replica | 945 |
  | Băng thông ra internet | Khoảng 37 TiB/tháng: tin đẩy 1 KB, heartbeat, đọc inbox 5 KB | 3.494 |
  | Load balancer | Phí xử lý dữ liệu và rule | 444 |
  | Truyền dữ liệu giữa các zone | ScyllaDB nhân bản 3, khoảng 91 TiB | 930 |
  | ScyllaDB tháng 1 → tháng 12 | 9 TB → 110 TB, `n2d-highmem-16` với local SSD, chừa 50% đĩa cho compaction, chưa tính nén | 5.397 → 51.268 |
  | **Tổng** | | **18.297 → 64.169** (₫475 triệu → ₫1,67 tỷ) |

  - Lưu trữ đi từ 30% lên 80% tổng chi phí trong năm đầu. Nén khoảng 2 lần thì phần ScyllaDB gần như giảm một nửa.
  - Băng thông ra internet lớn thứ hai; Kafka chỉ khoảng 5%.
  - Gateway là phần tính toán đắt nhất: đo được 100.000 kết nối mỗi máy thay vì 50.000 thì phần này giảm một nửa.
  - Chưa tính giảm giá cam kết 1–3 năm (20–57%), giám sát và sao lưu.
- **Chi phí bản demo bậc S:** xem mục 5.8.

### 5.3 Vận hành

- Bậc L chạy bốn hệ thống có trạng thái (PostgreSQL, ScyllaDB, Kafka, Valkey) và ba ứng dụng. Bậc M chỉ cần hai hệ thống có trạng thái.
  Hai hệ thống thêm vào là cái giá của bậc L: thêm sao lưu, nâng cấp, giám sát và người trực.
- Gateway giữ kết nối nên mỗi lần deploy phải rút từng máy một, mỗi máy 50.000 người nối lại.

### 5.4 Thứ khó đổi về sau

| Khó đổi | Dễ đổi |
|---|---|
| Khoá partition của bảng `messages` | Số gateway, số worker |
| Cách tạo `message_id` | Mọi thứ trong Valkey (hạn sống, cách heartbeat) |
| Key và số partition của `dm.messages` | Thư viện, framework |
| Giao thức giữa client và gateway | Kho lưu ảnh |

Vì vậy bốn thứ ở cột trái phải chốt bằng ADR trước khi viết code liên quan.

### 5.5 Một người làm

- Phần dựng thật là lõi (mục 8). Phần còn lại của bậc L chỉ tồn tại dưới dạng bảng tính năng lực ở mục 2.
- Trên laptop: 1 broker Kafka với 6 partition, 1 node ScyllaDB, 1 Valkey, 2 gateway, 2 worker, 1 api.
  Ước lượng 7–8 GB RAM, trong đó năm JVM chiếm khoảng 3 GB; máy có 15,8 GB. Con số này phải đo lại ở giai đoạn 0.

### 5.6 Đi lên từ bậc thấp

- Thứ tự dựng trùng với thứ tự các bậc: giai đoạn 3 chạy một gateway (dáng bậc S), giai đoạn 4 thêm gateway thứ hai và bảng tra (dáng bậc M, cộng Kafka).
- Nếu làm sản phẩm thật từ con số 0, nên bắt đầu ở bậc S và chỉ thêm thành phần khi con số ở mục 2.1 tới. Plan này đi thẳng lên L vì mục tiêu là học bài toán của bậc L.

### 5.7 Khi phỏng vấn

- Nói được: "thiết kế cho 10 triệu người dùng ngày theo bảng tính năng lực; đã đo trên một node được X kết nối và Y tin/giây".
- Không nói: "hệ thống chịu được 10 triệu người dùng".
- Câu hỏi sẽ gặp và câu trả lời thật:
  - "Sao không dùng PostgreSQL cho hết?" Ở bậc S và M thì nên dùng. Bậc L có 36 TB/năm.
  - "Kafka có cần không?" Không vì thông lượng. Chọn vì thứ tự, chạy lại và tách độ trễ gửi; ghi trực tiếp cũng chạy được.
  - "Sao demo chỉ một node mỗi thành phần?" Thiết kế cho bậc L, chạy ở quy mô bậc S để vừa túi tiền. Con số bậc L đến từ bảng tính năng lực và số đo từng đơn vị, không đến từ việc chạy thật ở quy mô đó.
- Cách ghi trên CV: "Designed for 10M DAU / 1M concurrent connections from a capacity model; built the full stack (Java 25, Spring Boot, Kafka, ScyllaDB, PostgreSQL, Valkey, WebSocket) and deployed it on GKE with Terraform; measured X connections per gateway and Y msg/s per partition."

### 5.8 Triển khai demo: bậc S trên GKE, tạo theo nhu cầu

- **Hình dạng:** một cluster GKE Standard zonal ở `asia-southeast1`, một node `e2-standard-4` (4 vCPU, 16 GB). Thiếu bộ nhớ thì thêm node thứ hai.
- **Bên trong cluster:**
  - Kafka 1 broker KRaft, ScyllaDB 1 node ở chế độ developer, Valkey 1 node, PostgreSQL 1 node; mỗi cái là một StatefulSet có ổ đĩa riêng.
  - 2 gateway, 2 worker, 1 api là Deployment.
  - Gateway API đưa HTTPS và WebSocket ra ngoài.
- **Vòng đời:** `terraform apply` → script nạp dữ liệu mẫu → demo → `terraform destroy`. Dữ liệu demo mất khi xoá cụm; chấp nhận được vì luôn nạp lại bằng script.
- **Phương án khác:**
  - Một VM chạy Docker Compose: đơn giản và rẻ nhất (khoảng ₫3,5 triệu/tháng nếu bật liên tục), nhưng không có Kubernetes.
  - GKE + dịch vụ managed (Cloud SQL, Memorystore, Managed Kafka): ít tự vận hành, khoảng ₫20 triệu/tháng; riêng Managed Kafka nhỏ nhất (3 vCPU) đã khoảng ₫5,85 triệu/tháng.
  - Bật liên tục để nhà tuyển dụng tự mở: sau 02/01/2027 tốn khoảng ₫3,5 triệu/tháng tiền thật.
- **Chi phí khi bật** (giá on-demand ngày 30/11/2026): node khoảng $0,165/giờ, rule load balancer $0,028/giờ, phí quản lý cluster $0,10/giờ được free tier GKE ($74,40/tháng mỗi billing account) trả.
  Tổng khoảng ₫5.000–6.000/giờ; một buổi demo 3 giờ khoảng ₫20.000. Image trong Artifact Registry tốn vài nghìn đồng/tháng.
- **Credit:** ₫7.791.151 hết hạn 02/01/2027, ₫519.412 còn lại tới 2027. Sau đó tiền trừ vào thẻ; cảnh báo email ở mức ₫1.000 tiền thật đã được đặt.
- **Chấp nhận:** tự vận hành bốn hệ thống có trạng thái trong Kubernetes; demo không có độ sẵn sàng cao.
- **Đổi khi:** cần link demo luôn mở, thì chuyển sang một VM `e2-standard-4` Spot (khoảng ₫2,2 triệu/tháng).

## 6. Lựa chọn công nghệ

Phiên bản theo kết quả tra ngày 28/11/2026; phần Java tra ngày 30/11/2026.

### 6.0 Ngôn ngữ và framework: Java 25 + Spring Boot 4.2

- **Dùng cho:** cả ba ứng dụng. Code viết kiểu tuần tự (blocking) chạy trên virtual thread, một mô hình lập trình cho cả `api`, `gateway` và `worker`.
- **So với:**
  - Go: gateway nhẹ hơn, file chạy nhỏ, ít lớp ẩn; ít tin tuyển dụng backend hơn Java (theo hiểu biết của mình).
  - Spring WebFlux (reactive): ít thread, chạy trên Netty; code khó đọc và khó debug hơn hẳn, và virtual thread đã giải quyết phần lớn lý do phải dùng nó.
  - Quarkus, Micronaut: khởi động nhanh, ít RAM hơn; ít gặp trong tin tuyển dụng hơn Spring Boot.
- **Vì sao Java 25:** là bản LTS mới nhất. Từ JDK 24, virtual thread không còn bị ghim vào thread hệ điều hành khi vào khối `synchronized` (JEP 491); bản 21 vẫn bị.
- **Chấp nhận:** mỗi JVM tốn vài trăm MB và cần thời gian làm nóng; Spring tự cấu hình nhiều thứ không nhìn thấy trong code.
- **Lý do thật:** một phần là kỹ thuật (virtual thread đủ cho bài toán), một phần là Spring Boot hay được đòi trong tin tuyển dụng backend Java.
- **Rủi ro:** Spring Boot 4.2.0 ra ngày 19/11/2026. Thư viện nào chưa theo kịp thì dùng 4.1.3.

### 6.1 Giao thức realtime: WebSocket

- **So với:**
  - Server-Sent Events: đơn giản, nhưng một chiều; gửi lên phải dùng request riêng.
  - Long polling: chạy mọi nơi, tốn request, trễ cao.
  - MQTT: hợp mạng di động yếu (theo hiểu biết của mình Instagram dùng cho app di động), nhưng cần thêm broker và trình duyệt vẫn bọc qua WebSocket.
  - gRPC streaming: kiểu dữ liệu chặt, trình duyệt không gọi trực tiếp được.
- **Chấp nhận:** kết nối có trạng thái; load balancer phải hỗ trợ kết nối dài.

### 6.2 Tầng WebSocket: Spring WebSocket (`WebSocketHandler` thô) trên Tomcat

- **So với:**
  - STOMP trên Spring: có sẵn khái niệm subscribe và destination, nhưng mang mô hình broker riêng, không khớp với luồng Kafka + pub/sub của plan.
  - Netty trực tiếp: ít bộ nhớ nhất mỗi kết nối; viết theo event loop và callback, code phức tạp hơn hẳn.
  - Spring WebFlux: cũng chạy trên Netty, phải viết reactive.
- **Được:** đẩy tin xuống qua `ConcurrentWebSocketSessionDecorator`, có sẵn giới hạn bộ đệm và thời gian gửi cho client đọc chậm.
- **Chấp nhận:** mỗi kết nối giữ bộ đệm đọc và ghi của Tomcat trên heap. Giả định 50.000 kết nối mỗi gateway phải đo ở giai đoạn 5; nếu không đạt thì chuyển riêng gateway sang Netty.

### 6.3 Message bus: Apache Kafka 4.4 (KRaft)

- **Dùng cho:** nhật ký bền, thứ tự theo thread, chạy lại khi worker lỗi.
- **So với:**
  - Không dùng bus: ít hệ thống nhất; gặp vấn đề ghi kép ở mục 4.2.
  - NATS JetStream: nhẹ, viết bằng Go; hệ sinh thái nhỏ hơn và ít gặp trong tin tuyển dụng hơn.
  - Redpanda: tương thích giao thức Kafka, nhẹ hơn; giấy phép không hoàn toàn mã nguồn mở.
  - RabbitMQ: hợp hàng đợi công việc; không sinh ra để chạy lại và giữ thứ tự theo khoá.
  - Valkey Streams: không thêm hệ thống; độ bền kém hơn một log chuyên dụng.
- **Chấp nhận:** nặng nhất trong các lựa chọn (khoảng 1 GB RAM trên laptop). 5 MB/giây không cần tới Kafka; đây là lựa chọn, không phải bắt buộc.

### 6.4 Client Kafka: Spring for Apache Kafka (bọc `kafka-clients` chính thức)

- **So với:**
  - `kafka-clients` trần: thấy rõ vòng `poll` và commit; tự viết phần thử lại và dead-letter.
  - Spring Cloud Stream: thêm một tầng trừu tượng để đổi được broker; không cần vì chỉ dùng Kafka.
  - Reactor Kafka: chỉ hợp khi cả ứng dụng viết reactive.
- **Được:** `DefaultErrorHandler` thử lại có giãn cách và giữ thứ tự trong partition; `DeadLetterPublishingRecoverer` chuyển tin hỏng sang topic dead-letter. Hai thứ này khớp với mục 4.8.
  Client Java là bản tham chiếu nên tính năng mới của Kafka tới đây trước; share groups có từ Spring Kafka 4.0.
- **Chấp nhận:** vòng `poll`, commit offset và rebalance bị container che. Phải đọc để hiểu nó commit lúc nào (mặc định `AckMode.BATCH`: commit sau khi xử lý xong cả lô vừa `poll`).

### 6.5 Lưu tin nhắn: ScyllaDB 2026.3

- **Dùng cho:** 38.000 ghi/giây và 36 TB/năm; đọc theo khoảng trong một thread.
- **So với:**
  - PostgreSQL chia bảng theo thời gian: đủ tới bậc M; bậc L phải chia shard thủ công.
  - Apache Cassandra 5.0: Apache 2.0, cùng CQL; chạy JVM nên nặng hơn trên laptop.
  - HBase: cần HDFS và ZooKeeper.
  - DynamoDB: không phải vận hành; khoá vào AWS, tốn tiền khi đo tải.
  - MongoDB: linh hoạt; ghi theo thời gian trong một partition không tự nhiên bằng wide-column.
- **Chấp nhận:** không join, không transaction nhiều dòng; giấy phép source-available và không phủ bậc L (mục 5.2).
- **Driver:** ScyllaDB Java Driver 4.19 (nhánh của DataStax driver, biết shard), viết CQL bằng prepared statement.
  So với Spring Data Cassandra: có repository sẵn, nhưng giấu CQL và dùng driver không biết shard.
- **Đường lui:** Cassandra, chủ yếu đổi cấu hình vì cùng CQL.

### 6.6 Dữ liệu quan hệ: PostgreSQL 19

- **Dùng cho:** user, follow, thread, thành viên; cần ràng buộc (hai người chỉ có một thread 1-1).
- **So với:** dồn hết vào ScyllaDB (bớt một hệ thống, mất ràng buộc duy nhất); MySQL (tương đương ở quy mô này; chọn PostgreSQL vì `INSERT ... ON CONFLICT ... RETURNING` gọn cho việc tạo thread 1-1 không trùng).
- **Chấp nhận:** hai kho dữ liệu, không có transaction chung.
- **Rủi ro:** bản 19 ra ngày 19/11/2026. Driver hoặc image lỗi thì dùng 18.

### 6.7 Truy cập PostgreSQL: Spring Data JPA (Hibernate) + HikariCP, migration bằng Flyway

- **So với:**
  - `JdbcClient` của Spring: SQL viết tay, không lớp ẩn; đủ cho năm bảng.
  - jOOQ: SQL được kiểm tra kiểu lúc biên dịch; thêm bước sinh code.
  - MyBatis: SQL trong XML hoặc annotation, tự ánh xạ kết quả.
  - Liquibase thay Flyway: mạnh hơn về rollback; Flyway chỉ cần file SQL đánh số.
- **Lý do thật:** về kỹ thuật `JdbcClient` là đủ. Chọn JPA vì nó hay được đòi trong tin tuyển dụng backend Java và hay bị hỏi khi phỏng vấn (N+1, lazy loading, phạm vi transaction).
- **Chấp nhận:** SQL bị giấu; truy vấn cần `ON CONFLICT` phải viết native query. Bật log SQL khi phát triển, đặt `ddl-auto=validate` để schema chỉ do Flyway đổi.
- **Đổi khi:** một truy vấn nóng cần SQL tối ưu tay; chuyển riêng truy vấn đó sang `JdbcClient`.

### 6.8 Valkey 9

- **Dùng cho:** bảng tra kết nối, bộ đếm, chống trùng, cache thành viên, pub/sub.
- **So với:** Redis 8 (gần như cùng lệnh; Valkey là bản BSD của Linux Foundation); etcd/ZooKeeper (nhất quán mạnh, không hợp dữ liệu đổi mỗi giây); NATS (tốt cho pub/sub, thêm một hệ thống cho một việc).
- **Chấp nhận:** mọi thứ trong Valkey phải dựng lại được hoặc mất cũng không sao.
- **Client:** Lettuce qua Spring Data Redis (mặc định của Spring, bất đồng bộ, có pub/sub).
  So với: Jedis (blocking, đơn giản); Valkey GLIDE (client chính thức của Valkey, mới hơn); Redisson (nhiều cấu trúc phân tán dựng sẵn, không cần).

### 6.9 Phần còn lại

| Việc | Chọn | So với | Chấp nhận |
|---|---|---|---|
| HTTP | Spring MVC trên Tomcat, virtual thread | WebFlux; Javalin; Quarkus | Thêm lớp tự cấu hình của Spring |
| Xác thực | Spring Security + JWT 15 phút, refresh token trong PostgreSQL | Session trong Valkey: thu hồi ngay, mỗi request thêm một lần tra. Tự viết filter với `jjwt`: ít lớp ẩn hơn | Không thu hồi tức thì; phải học chuỗi filter của Spring Security |
| Đo | Micrometer + Actuator xuất metric Prometheus, Grafana | Thêm trace OpenTelemetry: thấy đường đi của một tin qua Kafka | Chưa có trace cho tới sau lõi |
| Đo tải | k6 | Gatling (DSL Java); tự viết client Java | Nếu k6 không giữ nổi số kết nối thì viết client Java bằng virtual thread |
| Build | Maven nhiều module + Maven Wrapper | Gradle: build nhanh hơn, cấu hình linh hoạt hơn | Build chậm hơn Gradle |
| Test | JUnit + Testcontainers (Kafka, ScyllaDB, PostgreSQL, Valkey thật trong container) | Mock các kho dữ liệu: nhanh, nhưng không bắt được lỗi offset, CQL, pub/sub | Test tích hợp chậm, cần Docker trên máy và trên CI |
| CI | GitHub Actions: build và test trên mỗi push | Jenkins, GitLab CI: phải tự dựng máy chủ | Bị giới hạn số phút miễn phí của repo private |
| Chạy | Docker Compose khi phát triển; GKE zonal cho demo (mục 5.8) | Kubernetes cả khi phát triển: chậm vòng sửa-chạy | Tự vận hành Kafka, ScyllaDB, Valkey, PostgreSQL bằng StatefulSet |
| Hạ tầng | Terraform cho cluster GKE, mạng, Artifact Registry; manifest Kubernetes bằng Kustomize | Script `gcloud`: không có trạng thái, khó xoá sạch. Pulumi: viết bằng ngôn ngữ lập trình, ít gặp hơn. Helm: thêm template cho 5 ứng dụng nhỏ | Thêm một công cụ phải học |
| Client | Web React lấy từ một repo Instagram clone mã nguồn mở, sửa phần Direct Message | Tự viết giao diện: tốn thời gian vào phần không phải trọng tâm backend. Client dòng lệnh: nhanh, nhưng không có gì để nhìn khi demo | Phải đọc và sửa code người khác; chỉ dùng repo có giấy phép cho phép (MIT, Apache-2.0) và ghi rõ nguồn |
| Ảnh (sau lõi) | MinIO + URL ký sẵn | Tải qua `api`: đơn giản, server gánh băng thông | Client làm hai bước |

## 7. Mô hình dữ liệu

### PostgreSQL

| Bảng | Cột chính | Ghi chú |
|---|---|---|
| `users` | `id`, `username` (duy nhất), `password_hash`, `display_name` | |
| `follows` | `follower_id`, `followee_id` | Khoá chính là cặp |
| `threads` | `id`, `kind`, `direct_key`, `title`, `created_at` | `direct_key` = hai user id đã sắp xếp, duy nhất |
| `thread_members` | `thread_id`, `user_id`, `role`, `status`, `joined_at` | `status` = `pending` là tin nhắn chờ |
| `refresh_tokens` | `id`, `user_id`, `token_hash`, `expires_at` | |

### ScyllaDB

| Bảng | Khoá partition | Khoá sắp xếp | Truy vấn | Giai đoạn |
|---|---|---|---|---|
| `messages` | `(thread_id, bucket)` | `message_id` giảm dần | N tin mới nhất, cuộn ngược | Lõi |
| `inbox_by_user` | `user_id` | `thread_id` | Danh sách thread, tin cuối, con trỏ đã đọc | Lõi |
| `read_state_by_thread` | `thread_id` | `user_id` | Ai đã xem tới đâu | Sau lõi |
| `reactions` | `(thread_id, message_id)` | `user_id` | Reaction của một tin | Sau lõi |

- **`bucket` theo tháng.** Thread trung bình không cần; cần cho phần đuôi: một nhóm 5.000 tin mỗi ngày sinh khoảng 900 MB mỗi năm trong một partition.
  Mất: cuộn lịch sử phải lùi từng tháng; dừng ở tháng tạo thread để khỏi quét tháng trống.
- **`inbox_by_user` sắp theo `thread_id`.** Cập nhật tin cuối là ghi đè một dòng, không sinh tombstone.
  Mất: phải đọc cả partition (trung bình 50 dòng) rồi sắp xếp trong ứng dụng.
- **Đã xem là một con trỏ**, không phải cờ trên từng tin. Mất: không biết từng tin được xem lúc nào.

## 8. Lộ trình

### Các giai đoạn

Mỗi giai đoạn là một milestone trên GitHub, mỗi việc là một issue. Giai đoạn kết thúc bằng thứ chạy được và một ADR trong `docs/adr/`.
Unit test viết kèm từng issue; giai đoạn 5 dành cho test tích hợp, kịch bản lỗi và đo tải. Metric cơ bản có từ giai đoạn 0; giai đoạn 6 dựng dashboard và cảnh báo.

| # | Giai đoạn | Khâu | Kết quả kiểm chứng được | Học ngược sau khi xong |
|---|---|---|---|---|
| 0 | Spec và khung dự án | Spec, plan | `docs/spec.md`; ADR cho bốn thứ khó đổi (mục 5.4); hợp đồng REST (OpenAPI) và giao thức WebSocket; `docker compose up` lên PostgreSQL, Valkey, Kafka, ScyllaDB; ba ứng dụng trả `/actuator/health`; CI chạy build và test | Viết spec và ADR, Maven nhiều module, Spring Boot, Docker Compose, GitHub Actions |
| 1 | Frontend | Implement | Giao diện lấy từ repo mã nguồn mở chạy được trên máy với dữ liệu giả; có màn hình đăng nhập, inbox, chat; README ghi nguồn và giấy phép | React, đọc code người khác, giấy phép mã nguồn mở |
| 2 | Danh tính và thread | Implement | Đăng ký, đăng nhập, follow, tạo thread 1-1 (tạo hai lần vẫn một thread); frontend đăng nhập được | Spring Data JPA, Flyway, Spring Security, JWT |
| 3 | Nhắn tin một gateway | Implement | Hai trình duyệt chat được; lịch sử phân trang; gửi lại cùng `client_msg_id` không sinh tin trùng; tin hỏng vào `dm.messages.dlq` | WebSocket, virtual thread, Spring Kafka, offset, CQL |
| 4 | Nhiều gateway | Implement | Hai người ở hai gateway nhận tin của nhau; chặn một tin đẩy thì client tự phát hiện và lấy lại; tắt một gateway thì nối lại không thiếu tin | Bảng tra, pub/sub, bộ đếm, đồng bộ theo con trỏ |
| 5 | Testing | Testing | Test tích hợp bằng Testcontainers chạy trong CI; kịch bản tắt gateway, tắt worker, dừng ScyllaDB, dừng Valkey; báo cáo k6 ở quy mô nhỏ; README có số đo | Testcontainers, k6, giảm tải, tắt máy êm |
| 6 | Monitoring | Monitoring | Dashboard Grafana: số kết nối, tin/giây, độ trễ gửi tới nhận, consumer lag, số tin vào dead-letter; cảnh báo khi lag hoặc tỉ lệ lỗi vượt ngưỡng | Micrometer, Prometheus, Grafana |
| 7 | Deployment (để sau) | Deployment | `terraform apply` dựng cluster và toàn bộ stack trong dưới 30 phút; script nạp dữ liệu mẫu; hai trình duyệt chat qua Gateway API; `terraform destroy` xoá sạch, trang Billing không còn tài nguyên tính phí | Kubernetes, StatefulSet, Gateway API, Terraform |

### Chỉ tiêu ở giai đoạn 5

Đây là mục tiêu, chưa phải kết quả. Số thật sẽ thay vào README, kể cả khi không đạt.

| Chỉ số | Mục tiêu trên laptop | Dùng để kiểm giả định nào |
|---|---|---|
| Kết nối trên một gateway | 10.000, đo bộ nhớ mỗi kết nối | 50.000 mỗi gateway ở bậc L |
| Tin/giây trên một partition | Đo, chưa đặt mục tiêu | 300 tin/giây, tức 64 partition |
| Độ trễ gửi tới nhận, p99 | Dưới 200 ms | |
| Tin mất khi tắt một gateway giữa lúc tải | 0 | |
| Tin trùng khi tắt worker giữa lúc tải | 0 | |

Giới hạn của phép đo: mọi kho dữ liệu chạy một node, không nhân bản. "0 tin mất" chỉ đúng khi tắt gateway hoặc worker;
tắt broker Kafka hay node ScyllaDB thì không kiểm được trên cấu hình này.
JVM cần làm nóng: bỏ hai phút đầu của mỗi bài đo, và ghi kích thước heap cùng bộ thu gom rác kèm mọi con số.
Đo trên laptop hoặc trên cụm GKE tạm với node `n2d` (CPU riêng nên số ổn định hơn E2; khoảng ₫29.000/giờ cho 3 máy). Ghi rõ loại máy kèm mọi con số.

### Sau lõi, theo thứ tự ưu tiên

1. Inbox và trạng thái: đã xem, chưa đọc, đang gõ, đang hoạt động.
2. Nhóm, reaction, thu hồi, trả lời, tin nhắn chờ.
3. Thông báo offline qua `dm.notifications`, share groups và dead-letter queue.
4. Gửi ảnh qua MinIO.
5. Trace OpenTelemetry.

## 9. Cấu trúc thư mục dự kiến

```
insta-clone/
  pom.xml                parent, quản lý phiên bản
  common/                auth, user, thread, message, inbox; kafka, scylla, postgres, valkey, metrics, config
  api/  gateway/  worker/          mỗi module một ứng dụng Spring Boot
  web/                   frontend React, lấy từ repo mã nguồn mở (ghi nguồn trong README)
  api/src/main/resources/db/migration/   Flyway cho PostgreSQL
  deploy/scylla/         file CQL, nạp bằng cqlsh khi khởi động
  deploy/compose/
  deploy/k8s/            manifest Kustomize: StatefulSet cho Kafka, ScyllaDB, Valkey, PostgreSQL; Deployment cho api, gateway, worker
  deploy/terraform/      cluster GKE, mạng, Artifact Registry
  scripts/seed-demo      nạp dữ liệu mẫu sau khi dựng cụm
  loadtest/              kịch bản k6
  docs/adr/              mỗi quyết định một file
  PLAN.md
```

## 10. Việc phải kiểm chứng

- [x] Share groups phía Java: Spring for Apache Kafka hỗ trợ từ 4.0 (`ShareKafkaMessageListenerContainer`), kiểm tra ngày 30/11/2026. Dead-letter queue cấu hình ở broker (`errors.deadletterqueue.*`, `share.version` = 2), kiểm tra ngày 28/11/2026. Còn phải chạy thử đầu-cuối.
- [ ] Spring Boot 4.2 quản lý `kafka-clients` và Spring Kafka bản nào, và bản đó có làm việc được với broker 4.4 không.
- [x] Giấy phép ScyllaDB (v1.1, 12/04/2026): dùng miễn phí được trong giới hạn 10 TB và 50 vCPU nếu chưa là khách hàng trả tiền trong 12 tháng. Cấm bán dạng SaaS/DBaaS. Có thể bị sửa hoặc thu hồi; có điều khoản telemetry và kiểm toán. Kiểm tra ngày 28/11/2026; không phải tư vấn pháp lý.
- [ ] `ConsumerRecord.timestamp()` trả về thời điểm `LogAppendTime` của broker (`timestampType()` là `LOG_APPEND_TIME`), và thời điểm đó không lùi trong một partition khi chạy bình thường (mục 4.3).
- [ ] Năng lực một node Valkey trên máy này, để kiểm con số 170.000 lệnh/giây cần mấy node.
- [ ] Lettuce chạy ổn với Valkey 9, gồm `SET ... NX GET` và pub/sub. Không ổn thì thử Valkey GLIDE.
- [ ] pgJDBC, Hibernate và image Docker đã chạy ổn với PostgreSQL 19 chưa. Chưa thì dùng 18.
- [ ] ScyllaDB Java Driver 4.19.4.0 (ra ngày 02/11/2026) chạy ổn trên Java 25.
- [ ] Máy có OpenJDK 21.0.1, chưa có Maven. Cài JDK 25 và dùng Maven Wrapper, hoặc build hoàn toàn trong Docker (máy đã có Docker 27.0.3).
- [ ] ScyllaDB chạy ổn trong GKE trên một node chung với các thành phần khác (`--smp 1`, giới hạn bộ nhớ khoảng 2 GB, chế độ developer).
- [ ] Welcome credit trả được cho GKE và Compute Engine: xem dòng chi phí đầu tiên trong Billing sau lần `terraform apply` đầu.
- [ ] Tổng bộ nhớ của cả stack vừa một node `e2-standard-4` (16 GB) sau khi trừ phần GKE giữ cho hệ thống.

## 11. Rủi ro

| Rủi ro | Cách xử lý |
|---|---|
| Phạm vi phình ra | Chỉ các giai đoạn 0–6 là bắt buộc. Không mở mục "sau lõi" khi giai đoạn 5 chưa có số đo |
| Thêm thành phần vì thấy hay | Mỗi thành phần mới phải có một dòng trong bảng 2.5 với con số ép nó |
| Giả định tải sai | Mọi số ở mục 2.2 là tự đặt. Đổi một giả định thì tính lại bảng 2.3, không sửa tay kết luận |
| Số đo trên laptop bị hiểu thành năng lực bậc L | Mục 5.7 và giới hạn phép đo ở mục 8 |
| Dựng bằng AI nhanh hơn tốc độ hiểu | Tự viết ADR bằng lời của mình sau mỗi giai đoạn |
| Stack quá mới | Mỗi thành phần ở mục 6 có đường lui |
| Spring tự cấu hình thứ mình không hiểu | ADR mỗi giai đoạn ghi cấu hình nào đã đổi so với mặc định và vì sao |
| Quên xoá cụm demo, trả tiền thật sau 02/01/2027 | `terraform destroy` là bước cuối của mọi buổi demo; cảnh báo email khi chi phí thật chạm ₫1.000 |

## 12. Nguồn tham khảo

- [Making Direct Messages Reliable and Fast — Instagram Engineering](https://instagram-engineering.com/making-direct-messages-reliable-and-fast-a152bdfd697f)
- [Launching Instagram Messaging on desktop — Engineering at Meta](https://engineering.fb.com/2022/07/26/web/launching-instagram-messaging-on-desktop/)
- [The Underlying Technology of Messages — Engineering at Meta](https://engineering.fb.com/2010/11/15/core-infra/the-underlying-technology-of-messages/)
- [Real-time Messaging — Slack Engineering](https://slack.engineering/real-time-messaging/)
- [How Discord Indexes Trillions of Messages](https://discord.com/blog/how-discord-indexes-trillions-of-messages)
- [Apache Kafka 4.4.0 Release Announcement](https://kafka.apache.org/blog/2026/10/22/apache-kafka-4.4.0-release-announcement)
- [Spring Boot 4.2.0 available now](https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/)
- [Kafka Queues (Share Consumer) — Spring for Apache Kafka](https://docs.spring.io/spring-kafka/reference/kafka/kafka-queues.html)
- [ScyllaDB Java Driver](https://github.com/scylladb/java-driver)
- [JEP 444: Virtual Threads](https://openjdk.org/jeps/444) và [JEP 491: Synchronize Virtual Threads without Pinning](https://openjdk.org/jeps/491)
- [ScyllaDB Software License Agreement](https://github.com/scylladb/scylladb/blob/master/LICENSE-ScyllaDB-Source-Available.md) và [FAQ](https://www.scylladb.com/source-available-faq/)
- [minghsu0107/go-random-chat](https://github.com/minghsu0107/go-random-chat) — repo tham chiếu kiến trúc (viết bằng Go; chỉ tham khảo kiến trúc)
