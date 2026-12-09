# FlowProof

FlowProof phân tích mã nguồn Java theo layout Maven đơn module và xuất endpoint cùng đồ thị lời gọi tĩnh qua CLI. Yêu cầu JDK 21 và Maven.

Milestone 02 — Flow Explorer đã có đủ chức năng của bản phân tích tĩnh cơ bản. Phạm vi nghiệm thu gồm source theo layout Maven, source root bổ sung được chỉ định và dependency JAR từ classpath. Các quan hệ dependency được khám phá qua cạnh gọi method và quan hệ implementation đã phân giải.

| Tiêu chí Milestone 02 | Chức năng nghiệm thu |
|---|---|
| Graph model và truy vấn quan hệ | Method có chữ ký làm định danh, cạnh gọi có vị trí source, trạng thái phân giải và ngữ cảnh |
| Duyệt xuôi | `flow` từ HTTP endpoint hoặc method, giới hạn độ sâu, mở implementation khả dĩ |
| Duyệt ngược | `callers` từ method, các vị trí gọi, endpoint liên quan và quan hệ qua interface |
| Quan hệ vòng | Đánh dấu `[cycle]` theo nhánh, giữ những nhánh độc lập cùng gọi một method |
| Nhánh cơ bản | Ngữ cảnh if/else, guard return/throw, short-circuit và callback, cùng các điểm thoát riêng |
| CLI và đối chiếu source | Chọn overload, file/dòng, lọc package, đếm cạnh bị ẩn và chi tiết cảnh báo |
| Source qua module | Nhiều `--source-root` cùng classpath JAR, giữ nhãn static/potential/unresolved |

Quy trình build từ đầu bên dưới đã đạt 32 test. Kiểm tra CLI thực tế trên Alert gồm tìm endpoint tạo report, duyệt xuôi từ `ReportServiceImpl.createReport` và truy ngược từ `KafkaProducerService.sendMessage` tới hai endpoint liên quan. Các giới hạn về CFG, runtime, mã sinh tự động và kiểu Java chưa được hỗ trợ được ghi ở cuối tài liệu.

Biên dịch và kiểm thử từ thư mục gốc FlowProof.

```bash
mvn test dependency:copy-dependencies -DincludeScope=runtime
```

Lọc endpoint và xem cây lời gọi của một endpoint cụ thể.

```bash
PROJECT=/path/to/module
CP='target/classes:target/dependency/*'
java -cp "$CP" io.flowproof.Main endpoints "$PROJECT" --filter createReport
java -cp "$CP" io.flowproof.Main flow "$PROJECT" 'POST /api/report/create' --depth 3
java -cp "$CP" io.flowproof.Main flow "$PROJECT" 'OrderService.createOrder' --depth 3
```

`flow` ưu tiên kết quả endpoint theo cách chọn cũ. Nếu không có endpoint khớp, lệnh tìm method bằng tên hoặc chữ ký đầy đủ. Tên method trùng hoặc overload sẽ tạo danh sách ứng viên để chọn lại. Có thể truyền chữ ký đầy đủ trong dấu nháy để chọn chính xác.

Các truy vấn hỗ trợ `--diagnostics` ở bất kỳ vị trí nào sau đối số truy vấn. Tùy chọn hiển thị từng cảnh báo khai báo/hierarchy và các vị trí gọi chưa phân giải trong phạm vi truy vấn. Mặc định CLI chỉ ghi số lượng cảnh báo; `flow` vẫn ghi lý do unresolved ngay cạnh lời gọi. `--help` hoặc `-h` hiển thị cú pháp mà không quét project.

```bash
java -cp "$CP" io.flowproof.Main flow "$PROJECT" \
  'orders.OrderService.find(long)' --depth 2 --diagnostics
```

Truy ngược những nơi gọi một method bằng lệnh `callers`. Có thể chọn theo tên như `KafkaProducerService.sendMessage` hoặc chữ ký đầy đủ kèm kiểu tham số.

```bash
java -cp "$CP" io.flowproof.Main callers "$PROJECT" 'OrderService.createOrder' --depth 3
```

Tên method chính xác được ưu tiên trước kết quả tìm một phần tên. Nếu có nhiều overload hoặc nhiều class khớp, lệnh liệt kê các chữ ký ứng viên và trả mã thoát 2 để người dùng chọn lại. Method không có trong source đã lập chỉ mục trả mã thoát 1. Method có trong source nhưng chưa tìm thấy caller đã phân giải vẫn trả mã thoát 0 với thông báo tương ứng.

Cây `flow` và `callers` mặc định rút gọn chữ ký thành dạng `ReportServiceImpl.createReport(Long, CreateReportRequest)`. Chữ ký đầy đủ tiếp tục dùng làm khóa đồ thị và xuất trong danh sách ứng viên khi chọn method. Nếu nhiều chữ ký rút gọn thành cùng một nhãn, những chữ ký đó được hiển thị đầy đủ để phân biệt.

Thêm `--package vn.alert` vào `flow` hoặc `callers` để thu gọn các lời gọi ngoài package đó và các package con. Tại mỗi cấp, CLI ghi số cạnh gọi trực tiếp đã ẩn. Prefix được so theo ranh giới package, nên `vn.alert` không khớp `vn.alerting`. Tùy chọn chỉ tác động phần hiển thị; độ sâu truy vấn và dữ liệu phân tích giữ nguyên.

Các lời gọi `unresolved` trong cây `flow` luôn được giữ. Node ngoài package có đường dẫn tới code được chọn hoặc unresolved trong độ sâu hiện tại được giữ với nhãn `[bridge outside package]`. Điều này giữ rõ quan hệ qua method trung gian. Node gốc được chọn vẫn xuất hiện dù ở ngoài package lọc. Getter/setter thuộc package đã chọn tiếp tục xuất hiện.

Nếu module dùng thư viện ngoài, tạo file classpath bằng Maven của project được phân tích rồi truyền file đó cho FlowProof. Lệnh Maven cần các dependency, gồm module anh em, đã có trong Maven repository hoặc có thể tải được.

```bash
mvn -q -f "$PROJECT/pom.xml" dependency:build-classpath \
  -DincludeScope=compile -Dmdep.outputFile=/tmp/flowproof-classpath.txt
java -cp "$CP" io.flowproof.Main flow "$PROJECT" 'POST /api/report/create' \
  --depth 3 --classpath-file /tmp/flowproof-classpath.txt
```

`--classpath-file` nhận danh sách JAR hiện có, phân cách theo hệ điều hành (Linux dùng dấu hai chấm). Các JAR này giúp phân giải kiểu và chữ ký method. Khi muốn đọc tiếp thân method ở module anh em, thêm từng thư mục source bằng `--source-root`. Có thể lặp tùy chọn này. Đường dẫn tương đối được tính từ thư mục chạy lệnh.

```bash
java -cp "$CP" io.flowproof.Main flow "$PROJECT" 'POST /api/report/create' \
  --classpath-file /tmp/flowproof-classpath.txt \
  --source-root /path/to/sibling/src/main/java --depth 3
```

Ví dụ trên Alert đã được kiểm chứng với endpoint tạo report. `ALERT_ROOT` trỏ đến thư mục cha chứa các module `alert-api`, `alert-common-service`, `alert-core-repository` và `alert-kafka`. Tạo lại file classpath khi dependency của Alert thay đổi hoặc file tạm bị xóa.

```bash
ALERT_ROOT=/home/hiubeo/Documents/alert/alert-api
CP='target/classes:target/dependency/*'
mvn -q -f "$ALERT_ROOT/alert-api/pom.xml" dependency:build-classpath \
  -DincludeScope=compile -Dmdep.outputFile=/tmp/flowproof-alert-classpath.txt
java -Xmx1024m -cp "$CP" io.flowproof.Main \
  flow "$ALERT_ROOT/alert-api" 'POST /api/v2/report/create' --depth 3 --package vn.alert \
  --classpath-file /tmp/flowproof-alert-classpath.txt \
  --source-root "$ALERT_ROOT/alert-common-service/src/main/java" \
  --source-root "$ALERT_ROOT/alert-core-repository/src/main/java" \
  --source-root "$ALERT_ROOT/alert-kafka/src/main/java"
```

Các nhánh đã kiểm tra gồm `IReportHandlerService.validateReport` đến thân method trong `ReportHandlerService`, `IReportRepository.createReport` đến `ReportRepositoryImpl` với lời gọi jOOQ `insertInto`, `IReportMetadataRepository.createReportMetadata` đến implementation tương ứng và `KafkaProducerService.sendMessage` đến `Producer.send`/`flush`. Các implementation tiếp tục mang nhãn `potential implementation`.

Các module được chọn ở ví dụ này cung cấp thân method xử lý nghiệp vụ. DTO, POJO và dependency khác vẫn được phân giải từ JAR khi chưa thêm source tương ứng. `--depth 3` dừng trước thân `timeRangeIsValid`; có thể tăng độ sâu để đọc tiếp. Các lời gọi trong lambda có thêm ngữ cảnh callback, đồng thời giữ method bao ngoài làm caller trong đồ thị.

`flow` tự hiển thị ngữ cảnh điều kiện và callback, kèm vị trí `file:line:column` của cấu trúc nguồn. Ví dụ ngữ cảnh của lời gọi Kafka trên Alert có dạng sau (đã lược bớt các lời gọi khác).

```text
ReportServiceImpl.createReport(Long, CreateReportRequest)
  if (error != null) [then]
    return expression
      [ẩn lời gọi Single.error khi lọc package vn.alert]
  continue via else of if (error != null); then ends with return
    return expression
      callback flatMap(reportId), argument 1
        return expression
          callback flatMap(reportMetadataId), argument 1
            if (reportMetadataId != null) [then]
              return expression
                -> KafkaProducerService.sendMessage(String, String, String)
```

`if (...) [then]` và `[else]` chỉ nhánh chứa lời gọi. `[condition]` chỉ lời gọi trong biểu thức kiểm tra. Với `&&` và `||`, phần bên phải có nhãn short-circuit. `continue via else/then` ghi nhận một nhánh trước đó kết thúc bằng `return` hoặc `throw`; điều kiện được hiểu tại vị trí kiểm tra, vì biến có thể thay đổi sau đó. Chỉ suy ra tiếp diễn qua các statement trực tiếp trong cùng block với kết thúc rõ ràng, có hỗ trợ block và if/else lồng nhau. Loop, try/catch/finally và lệnh nhảy khác cần phân tích control-flow sâu hơn.

`return` và `throw` hiện được xuất thành node riêng trong cây `flow`, kèm vị trí nguồn, kể cả `return;`, `return null;`, `return 42;` hoặc `throw new IllegalArgumentException("bad");`. Nếu biểu thức chứa lời gọi hoặc lambda, node mang nhãn `return expression` / `throw expression` và các lời gọi nằm bên dưới. Điều này giữ kết quả lọc package khi lời gọi thư viện bị ẩn. Một method chỉ chứa return/throw vẫn được mở ở độ sâu phù hợp; dấu `[…]` báo khi thân method chưa được mở vì giới hạn độ sâu.

Return trong lambda kết thúc lambda đó. Callback truyền trực tiếp làm đối số của method được ghi tên method, tên tham số lambda và số thứ tự đối số; lambda gán vào biến mang nhãn `invocation unknown`. Các node return/throw có thể nằm trong try/catch/finally. Throw có thể được catch, và finally có thể thay đổi kết quả thoát; cần đọc các vùng source tương ứng để xác định hành vi đó. Lambda trả về ngầm bằng biểu thức như `x -> x` chưa có node return riêng.

Các điểm thoát được giữ theo thứ tự duyệt AST cùng các lời gọi trong method và lambda bao trong nó. Return/throw được đặt trước các node con của biểu thức để đọc cấu trúc cây; đây là thứ tự trình bày source. Constructor hoặc method của class cục bộ có scope riêng và các điểm thoát của chúng được loại khỏi method bao ngoài.

Cây cũng gắn nhãn vị trí trong thân loop, try/catch/finally, switch entry và toán tử ba ngôi. Nhãn switch entry giữ cảnh báo về fall-through. Đây là các ngữ cảnh trích từ AST, chưa có CFG hoàn chỉnh, chứng minh tính khả thi của nhánh hay số lần lặp. Nhãn callback không xác định thời điểm chạy, thread, việc subscribe hay kết quả thực thi. Với `callers`, mỗi cạnh gọi mang danh sách ngữ cảnh tương ứng trong `[context: ...]`.

Khi lọc package, nhãn branch/callback/return được giữ ngay cả khi mọi lời gọi bên trong bị thu gọn. Độ sâu `--depth` chỉ đếm quan hệ gọi method; nhãn ngữ cảnh không làm tăng độ sâu.

Truy ngược Kafka producer trên cùng phạm vi source của Alert.

```bash
java -Xmx1024m -cp "$CP" io.flowproof.Main \
  callers "$ALERT_ROOT/alert-api" 'KafkaProducerService.sendMessage' --depth 3 --package vn.alert \
  --classpath-file /tmp/flowproof-alert-classpath.txt \
  --source-root "$ALERT_ROOT/alert-common-service/src/main/java" \
  --source-root "$ALERT_ROOT/alert-core-repository/src/main/java" \
  --source-root "$ALERT_ROOT/alert-kafka/src/main/java"
```

Kết quả trên Alert đã xác định lời gọi từ `ReportServiceImpl.createReport` tại dòng 379 đến `KafkaProducerService.sendMessage`. Truy ngược tiếp qua `IReportService.createReport` hiển thị hai endpoint `POST /api/v2/report/create` và `POST /api/v1/project-statistic/export-excel-topics`, kèm nhãn `potential dispatch` cho quan hệ qua interface.

Luồng phân tích hiện tại đi qua các bước sau.

```text
Project + source roots + JAR classpath
  -> Scanner
  -> AST và chỉ mục khai báo
  -> Endpoint được chọn
  -> Phân giải lời gọi trong các method đạt tới được
  -> Cây lời gọi tĩnh
```

Các kiểu và method được lập chỉ mục trước khi phân giải lời gọi. Truy vấn `flow` dùng BFS từ endpoint hoặc method được chọn để chỉ phân giải những method có thể đạt tới trong độ sâu đã chọn. Truy vấn `endpoints` chỉ cần chỉ mục khai báo. Các lệnh cũ `Main <project>` vẫn xuất báo cáo toàn module.

Truy vấn `callers` lập chỉ mục tên các lời gọi trong toàn bộ source đã chọn, sau đó phân giải các ứng viên và chỉ nối cạnh có chữ ký đích khớp. BFS truy ngược từ method được chọn đến các caller theo độ sâu yêu cầu. Chỉ mục AST dùng identity để hai lời gọi giống văn bản tại hai vị trí khác nhau được giữ riêng.

Cách đọc kết quả:

- `[file:line]` sau lời gọi trỏ đến vị trí gọi trong mã nguồn.
- `[declaration: file:line]` trỏ đến khai báo method đích.
- `potential implementation` chỉ implementation có quan hệ override interface tìm được trong source. Mỗi implementation khả dĩ được mở thành một nhánh. Việc chọn Bean theo Spring profile, qualifier và proxy cần thêm bằng chứng.
- `unresolved` giữ lại biểu thức gọi cùng lý do JavaSymbolSolver thất bại.
- `source chưa được lập chỉ mục` nghĩa là đã biết chữ ký method nhưng chưa có khai báo source trong báo cáo, thường là method từ JAR hoặc JDK.
- `[…]` đánh dấu thân method còn lời gọi nhưng đã tới giới hạn độ sâu.
- `[cycle]` đánh dấu cạnh quay lại một method trên nhánh hiện tại.
- `<-` trong kết quả `callers` chỉ nơi gọi tới method ở cấp trên; `[call: file:line]` chỉ vị trí gọi.
- `[via interface: ...; potential dispatch]` chỉ lời gọi tới interface có implementation khả dĩ là method đang truy vấn. Phân tích chưa xác định Bean Spring thực sự được dùng.
- `[endpoint: HTTP path]` gắn endpoint với caller là handler của API đó.
- `[depth limit]` trong cây truy ngược đánh dấu chỗ dừng vì độ sâu được chọn.
- `[ẩn N lời gọi ngoài package tại cấp này]` đếm các cạnh trực tiếp đã thu gọn ở cấp đó. Implementation ngoài package bị thu gọn có số đếm riêng.
- `[bridge outside package]` giữ một method trung gian ngoài package khi nhánh đó còn dẫn tới nội dung cần hiển thị.

`callers` chỉ xét những method và source root đã lập chỉ mục. Method từ JAR cần source tương ứng để trở thành đích truy vấn. Kết quả dùng các lời gọi phân giải được, cùng các quan hệ override interface đã nhận diện. Nếu có lời gọi cùng tên chưa phân giải được, CLI ghi số lượng cảnh báo. Việc chưa tìm thấy caller không chứng minh method không được sử dụng qua reflection, callback, method reference hoặc cơ chế runtime khác.

Phạm vi hiện tại gồm class/interface và các method khai báo trong source đã chọn. Các cạnh biểu diễn khả năng gọi theo mã nguồn. Lời gọi bên trong lambda giữ khóa caller là method bao ngoài và có thêm ngữ cảnh callback để nhận diện vùng source. Thứ tự node AST chưa mô tả thứ tự thực thi Java hay thời điểm callback chạy. Constructors, method references, cơ chế chọn implementation tổng quát và các method sinh bởi Lombok/MapStruct cần được hỗ trợ riêng. Nếu source được ưu tiên trước JAR mà thiếu method sinh tự động, một số lời gọi có thể hiện unresolved.

Các phần chính để đọc code:

- `ProjectAnalyzer` thiết lập type solver, lập chỉ mục và phân giải các lời gọi.
- `FlowExplorer` chọn endpoint, dựng cây và đánh dấu implementation khả dĩ.
- `CallerExplorer` chọn method, đảo chiều cạnh và dựng cây caller kèm nhãn quan hệ qua interface.
- `TreeDisplay` lọc prefix package và rút gọn chữ ký, giữ chữ ký đầy đủ nếu nhãn ngắn bị trùng.
- `CallContextAnalyzer` nhận diện nhánh, guard dừng sớm và callback trên đường từ lời gọi lên method chứa nó.
- `ExitFlowTest` kiểm chứng các điểm thoát không chứa lời gọi, scope lambda và class cục bộ, try/catch/finally và giới hạn độ sâu.
- `QueryOptions` xử lý đường dẫn source và file classpath.
- `ResolutionInputsTest` kiểm chứng lời gọi qua interface, overload, nhiều implementation, source root khác và dependency JAR.
- `Milestone02Test` nghiệm thu truy vấn xuôi từ method, truy ngược đến endpoint, lựa chọn overload, cảnh báo parse/unresolved và cú pháp CLI.

## Milestone 03 — Runtime Tracing

Milestone 03 thu thập bằng chứng method execution trong phạm vi package và cùng thread. Agent nằm ở Maven project riêng trong `agent/`, biên dịch bytecode Java 11. CLI vẫn dùng Java 21. Agent JAR shade và relocate Byte Buddy để tách dependency khỏi ứng dụng được quan sát.

Build và nghiệm thu cả hai phần từ thư mục gốc FlowProof:

```bash
mvn -q -f agent/pom.xml verify
mvn -q test dependency:copy-dependencies -DincludeScope=runtime
```

Lệnh `verify` của agent chạy unit test, đóng gói JAR rồi chạy các test JVM riêng với `-javaagent`. Các test xác nhận giá trị trả về, exception và kết quả ứng dụng vẫn đúng; có overload, đệ quy, nhiều thread, queue đầy, giới hạn event và cấu hình sai.

Chạy ví dụ Java nhỏ (dùng một đường dẫn output chưa tồn tại):

```bash
mkdir -p target/runtime-demo/classes
javac --release 11 -d target/runtime-demo/classes \
  agent/src/test/resources/sample-project/src/main/java/sample/Scenario.java
java '-javaagent:agent/target/flowproof-agent.jar=include=sample;output=target/runtime-demo/recording.jsonl' \
  -cp target/runtime-demo/classes sample.Scenario
java -cp 'target/classes:target/dependency/*' io.flowproof.Main \
  trace target/runtime-demo/recording.jsonl
```

Ví dụ tạo ba trace riêng: luồng main và hai worker thread. Đọc ID từ danh sách rồi chọn một trace để xem cây và liên kết source:

```bash
java -cp 'target/classes:target/dependency/*' io.flowproof.Main \
  trace target/runtime-demo/recording.jsonl --id 1 \
  --project agent/src/test/resources/sample-project
```

Agent nhận các tùy chọn phân cách bằng dấu chấm phẩy, nên đối số `-javaagent` được đặt trong dấu nháy.

| Tùy chọn | Ý nghĩa | Mặc định |
|---|---|---|
| `include` | Một prefix package ứng dụng, so theo ranh giới dấu chấm | Bắt buộc |
| `output` | Đường dẫn file JSONL mới, thư mục cha phải tồn tại | Bắt buộc |
| `capacity` | Số event tối đa đang chờ trong queue, từ 1 đến 1.000.000 | 8192 |
| `maxDepth` | Số frame tối đa mỗi thread, từ 1 đến 1024 | 256 |
| `maxEvents` | Tổng event được thử ghi trước khi bỏ các event tiếp theo, tối đa 100.000.000 | 100000 |

`output` dùng CREATE_NEW để tránh ghi đè trace cũ. Cấu hình sai hoặc không mở được output sẽ ghi thông báo `FlowProof disabled` qua logger và ứng dụng tiếp tục chạy. File trace và output build nằm dưới thư mục target đã được gitignore.

Trên một ứng dụng Spring Boot, thêm agent vào VM options hoặc lệnh chạy executable JAR. Ví dụ scope hẹp cho phần report của Alert:

```bash
java '-javaagent:/home/hiubeo/Documents/Flowproof/agent/target/flowproof-agent.jar=include=vn.alert.api.service.report;output=/tmp/alert-report-run01.jsonl;maxEvents=100000' \
  -jar /path/to/alert-api.jar
```

Sau khi thực hiện kịch bản và dừng JVM bình thường, đọc trace bằng CLI. Dùng `--project` để liên kết chữ ký runtime với source hiện tại; có thể thêm `--source-root` và `--classpath-file` như các lệnh phân tích tĩnh:

```bash
java -cp 'target/classes:target/dependency/*' io.flowproof.Main \
  trace /tmp/alert-report-run01.jsonl --id 1 \
  --project /home/hiubeo/Documents/alert/alert-api/alert-api \
  --classpath-file /tmp/flowproof-alert-classpath.txt
```

Agent đã được kiểm tra với executable JAR Spring Boot 2.6.7 trên JDK 21, gồm bean và proxy classloader, thu 14 span với summary không mất event. Phiên bản bytecode agent là Java 11; chưa chạy trên JVM 11 thực tế trong môi trường nghiệm thu này. Alert thật chưa được khởi động hoặc gọi API trong bước nghiệm thu.

Luồng xử lý runtime:

```text
JVM load class thuộc include
  -> Byte Buddy Advice chèn entry/exit
  -> TraceRecorder: ThreadLocal stack, spanId, traceId, parentId
  -> bounded queue: offer, không chờ ghi file
  -> một consumer ghi JSONL
  -> shutdown hook: ngừng nhận, drain tối đa 5 giây
  -> summary với số event mất / span còn mở / lỗi
  -> CLI kiểm tra tính đầy đủ, dựng cây và nối source
```

Schema JSONL version 1 gồm session header, event `enter`/`exit` và một summary cuối file. Mỗi event ghi method owner, tên, JVM descriptor (phân biệt overload), ID span/trace/parent, thread ID/name, timestamp tương đối bằng nanoTime, thời lượng và tên lớp exception khi thoát. Session ghi thời điểm bắt đầu theo epoch millis. Agent không thu argument, return value hoặc exception message.

`traceId` là ID của method gốc được quan sát đầu tiên trên thread, trong một session UUID. Các thread mới tạo trace riêng. Nó chưa phải request ID xuyên thread hay distributed trace ID. Parent-child chỉ bao phủ các method đã instrument; các khoảng qua code ngoài scope không có span riêng. Constructor, static initializer, native/abstract/synthetic/bridge method được bỏ qua. Lambda compiler sinh synthetic method không có span riêng, nhưng lời gọi method thông thường bên trong lambda có thể được ghi khi nằm trong scope.

Các trạng thái đọc trace:

- `COMPLETE within configured same-thread scope` nghĩa là có summary hợp lệ, số event khớp, các span có entry/exit, parent nhất quán, không báo dropped/depthSkipped/activeSpans/errors.
- `INCOMPLETE` xuất hiện khi thiếu summary, JSON bị cắt, mất event, giới hạn độ sâu, lỗi instrumentation hoặc quan hệ span không nhất quán. CLI trả mã 3 khi hiển thị recording incomplete.
- Trace không tồn tại trả mã 1; lỗi cú pháp lệnh/không đọc được file trả mã 2.
- Khi có nhiều trace, CLI liệt kê tối đa 50 trace và yêu cầu chọn bằng `--id`. Reader giữ tối đa 100.000 span trong bộ nhớ; vượt giới hạn sẽ báo incomplete. Hãy thu hẹp scope hoặc giảm budget event.
- `No observed methods` chỉ có nghĩa là không ghi nhận method thuộc scope, cần kiểm tra include, classloader và kịch bản đã chạy.

Queue đầy dùng chính sách bỏ event, đếm dropped và tiếp tục ứng dụng. Vượt budget event tiếp tục bị đếm dropped; không tăng queue vô hạn. Vượt độ sâu đếm depthSkipped. Writer flush khi queue rỗng hoặc idle; lúc ứng dụng đang chạy, file chưa có final summary. Kill cưỡng bức, disk lỗi hoặc drain timeout có thể để lại recording incomplete. Chi phí instrumentation và đồng bộ capture cần benchmark trước khi tăng phạm vi; các thời lượng là inclusive và có thể chứa overhead thu thập.

Liên kết source dùng chữ ký owner/method/parameter types từ descriptor runtime. Chỉ liên kết khi có đúng một khai báo phù hợp; generic erasure, mã sinh hoặc kiểu không phân giải được có thể cho `source: unknown`. Source hiện tại chưa được đối chiếu commit/hash với thời điểm ghi trace.

Phạm vi này chưa có RxJava/Executor context propagation, theo dõi subscribe/callback hoàn tất, HTTP request correlation, SQL/Redis/Kafka instrumentation chuyên biệt hay branch decision runtime. Method trả Single/Future chỉ được đo tới lúc method trả về. Thời điểm công việc async hoàn tất cần instrumentation tương ứng ở giai đoạn mở rộng. Stack cùng thread cũng áp dụng cho virtual thread, nhưng chưa có bộ nghiệm thu virtual thread riêng. Classloader cách ly không nhìn thấy helper của agent cần hỗ trợ riêng.

Các phần chính để đọc code runtime:

- `FlowProofAgent` chọn package, cài Byte Buddy transformer và loại trừ chính agent.
- `MethodAdvice` chèn entry/exit, bảo toàn exception và return của ứng dụng.
- `TraceRecorder` quản lý stack cùng thread, queue, ghi file và summary.
- `TraceRecording` đọc JSONL và xác minh bằng chứng trước khi gắn nhãn complete.
- `MethodIdentity` giải mã JVM descriptor.
- `TraceCommand` hiển thị timeline/tree và nối source.

### Milestone 04 · Task 04.1 — Method execution

```bash
java -cp 'target/classes:target/dependency/*' io.flowproof.Main \
  behavior target/runtime-demo/trace.jsonl --id 1 --project agent/src/test/resources/sample-project
```

Mỗi dòng method đếm số lần vào method trong trace đã chọn. Các cạnh nối hai span
cha–con quan sát được trên cùng thread. Cạnh đệ quy được giữ lại. Exception
được đếm tại method thoát bằng exception, kể cả khi caller bắt lỗi sau đó.
CLI ghép chữ ký với source hiện tại và liệt kê các method chưa quan sát trong
các lớp xuất hiện ở trace này. Với recording INCOMPLETE, số đếm chỉ phản ánh
những span đọc được. Lệnh dùng chung tùy chọn source và cách chọn trace với lệnh trace.

### Milestone 04 · Quyết định nhánh và bằng chứng hành vi

Để ghi thêm các lệnh IF của JVM, bật `branches=true` khi khởi động ứng dụng.
Từ thư mục Flowproof, sau khi build CLI và agent:

```bash
mkdir -p target/runtime-demo/classes
javac --release 11 -g -d target/runtime-demo/classes \
  agent/src/test/resources/sample-project/src/main/java/sample/Scenario.java
TRACE="target/runtime-demo/behavior-$(date +%s).jsonl"
java "-javaagent:agent/target/flowproof-agent.jar=include=sample;branches=true;output=$TRACE" \
  -cp target/runtime-demo/classes sample.Scenario
java -cp 'target/classes:target/dependency/*' io.flowproof.Main \
  behavior "$TRACE" --id 1 --project agent/src/test/resources/sample-project
```

Mỗi quyết định chứa span ID, số thứ tự lệnh IF trong method, dòng từ bytecode
(-1 nếu thiếu debug info) và hướng nhảy. Nhiều điều kiện cùng dòng vẫn có site
riêng. `jump` và `fallthrough` là hai hướng tại bytecode; javac có thể đảo điều
kiện Java. Phạm vi probe gồm các lệnh IF so sánh số nguyên, tham chiếu và null,
kể cả IF theo sau phép so sánh long/float/double. Switch, exception handler và
các method bị loại khỏi instrumentation nằm ngoài phạm vi. Agent giữ nguyên
operand cho lệnh IF gốc. Sự kiện nhánh dùng chung hàng đợi và ngân sách maxEvents.
Trace cũ version 1 vẫn đọc được; bật probe tạo version 2.

Các rule trả về loại bằng chứng, trace ID, span ví dụ và vị trí source khi ghép
được. OBSERVED đếm sự kiện thực. NOT_EXECUTED chỉ áp dụng cho hướng có số đếm
bằng 0 tại site đã gặp, trong trace đã chọn của recording đầy đủ. Khi recording
thiếu, kết luận hạ xuống NOT_OBSERVED. UNKNOWN dùng khi thiếu probe. Rule
STATIC_CALL so sánh cặp chữ ký caller/callee chính xác với cạnh cha–con quan sát
được. Nó cần cả hai khai báo trong source và không phân biệt hai call site cùng
đích. Interface dispatch, callback và thread khác có thể giải thích cạnh thiếu.

EXCEPTION_EXIT ghi class exception thoát method. EXCEPTION_CONTAINED là suy luận
từ exit lỗi của con và exit bình thường của cha trong recording đầy đủ; vị trí
catch vẫn cần kiểm tra trong source. SPRING_BOUNDARY ghi POTENTIAL khi method
đã quan sát hoặc lớp khai báo method có annotation Spring Transactional/Async
trực tiếp (tên đầy đủ hoặc import tường minh). Kết quả chỉ ra source để kiểm tra
cấu hình proxy. Transaction thật, commit/rollback và quan hệ giữa các executor
cần bằng chứng bổ sung. Meta-annotation, annotation kế thừa và wildcard import
chưa được phân tích. Liên kết source dùng phiên bản hiện tại trên máy.

### Milestone 05 · Change Intelligence

Chạy CLI từ FlowProof với `CP='target/classes:target/dependency/*'`.
Ví dụ dưới đây dùng hai recording cùng kịch bản. ID là ID riêng của mỗi recording.

```bash
java -cp "$CP" io.flowproof.Main snapshot before.jsonl --id 1 --scenario create-report --out before.json
java -cp "$CP" io.flowproof.Main snapshot after.jsonl --id 1 --scenario create-report --out after.json
java -cp "$CP" io.flowproof.Main impact /path/to/maven-module --base HEAD --snapshot before.json
java -cp "$CP" io.flowproof.Main behavior-diff before.json after.json
# Có thể so trực tiếp hai trace mà không cần xuất snapshot
java -cp "$CP" io.flowproof.Main behavior-diff before.jsonl after.jsonl --before-id 1 --after-id 1
```

**Impact.** FlowProof dùng Git để so commit đã chọn với working tree của một module
(`src/main/java`, gồm thay đổi staged, unstaged và file mới chưa bị ignore).
Source của commit được đọc từ blob vào thư mục tạm. Caller và endpoint được tìm
ở cả hai phiên bản, kể cả khi method cũ đã bị xóa. So sánh khai báo và thân
method bằng JavaParser. Đổi chữ ký có thể xuất hiện thành một lần xóa và thêm.
Thay đổi field, constructor, import hoặc annotation của lớp đưa các method khai
báo trong lớp vào diện xem xét. Phạm vi chính là class/interface có tên mà scanner
hỗ trợ. Dependency bên ngoài module, reflection và call chưa phân giải có thể làm
thiếu caller. `RERUN` liệt kê endpoint hoặc method cần kiểm tra. Với một
snapshot bổ sung, báo cáo chỉ ra kịch bản đã ghi nhận chữ ký liên quan.

**Snapshot.** File JSON version 1 lưu nhãn kịch bản, session/trace ID, package,
method gốc, trạng thái recording, thứ tự vào method và chỉ số cha trong trace,
số lần gọi, cạnh, exception, quyết định nhánh và tổng thời gian inclusive theo
method. File đích phải mới. Các tổng inclusive có thể chồng nhau khi đệ quy.

**Behavioral diff.** So sánh hai cây gọi cùng thread theo thứ tự entry, quan hệ
cha–con và số đếm. CLI yêu cầu trùng method gốc, package và nhãn scenario.
Người chạy chịu trách nhiệm dùng đầu vào và môi trường tương đương. Snapshot
chưa xác minh Git commit của binary. Site nhánh giữa hai build chỉ đối chiếu
theo chữ ký, dòng bytecode và ordinal; di chuyển code có thể làm đổi khóa.
Nếu một bên không có branch probe, CLI bỏ qua phần so nhánh. Nếu một recording
thiếu event, kết quả có nhãn INCOMPLETE và exit code 3. Số đếm vắng mặt trên
recording thiếu không đủ để xác nhận hành vi biến mất. Khác biệt thời gian
riêng lẻ không được dùng để kết luận regression.

### Milestone 06 · Scenario Engine

Mỗi file JSON mô tả một HTTP handler test, package ghi trace, dữ liệu của từng
case, số request được chạy đồng thời và kết quả mong đợi. Handler là class
public triển khai JDK HttpHandler, có constructor public không tham số.
Classpath của fixture (một thư mục classes hoặc JAR) và bodyFile được tính từ
vị trí file JSON. Dữ liệu test có thể ghi trực tiếp bằng body. So khớp response
body theo chuỗi chính xác, gồm cả khoảng trắng.

```bash
mvn -q package dependency:copy-dependencies -DincludeScope=runtime
mvn -q -f agent/pom.xml package
mkdir -p target/scenario-demo/classes
javac -d target/scenario-demo/classes demo/scenarios/src/scenariodemo/RecursiveHandler.java

CP='target/classes:target/dependency/*'
java -cp "$CP" io.flowproof.Main scenario plan demo/scenarios/recursive.json
java -cp "$CP" io.flowproof.Main scenario verify demo/scenarios/recursive.json
```

Plan in kỳ vọng đã khai báo. Verify khởi động JVM riêng có agent, bind loopback
với port do hệ điều hành cấp rồi gửi một request cho mỗi case. Các case trong
cùng run dùng chung handler và dữ liệu trong bộ nhớ của nó. Demo gửi độ sâu 3
và tín hiệu giả lập dependency lỗi -1. Đầu ra tương ứng là 200/3 và 503.
Trường expectedMethods so số lần vào từng chữ ký trong trace của request.
Runner dùng thread name theo ID case, yêu cầu đúng một root span khớp trên
thread đó. Công việc async chạy trên thread khác nằm ngoài phạm vi liên kết.

Mỗi run có thư mục mới dưới target/scenario-runs với host.log, trace.jsonl,
report.txt và một snapshot cho mỗi case ghép được. Dùng `--baseline <thư-mục-run-cũ>`
để so từng snapshot theo ID case, hoặc `--out <thư-mục-cha>` để đổi nơi lưu.
Sự khác biệt hành vi được in riêng với kết quả assertion. Mã thoát 0 khi kiểm
chứng đạt, 1 khi sai kỳ vọng, 2 khi lỗi thiết lập và 3 khi thiếu bằng chứng.
Timeout và concurrency do scenario khai báo. Runner thực thi mã handler trong
JVM local, phù hợp với fixture tin cậy; demo dùng dữ liệu test và lỗi 503 được
tạo trong handler. Scenario Engine hiện hỗ trợ HTTP fixture, không điều khiển
scheduler hoặc gây lỗi trên database/Kafka thật.

### Milestone 07 · MCP local

MCP client khởi động FlowProof bằng stdio, JSON-RPC 2.0, protocol 2025-06-18.
Server không cần API key. Client có thể gửi kết quả tool cho model mà client
đang sử dụng. Từ repo, build như phần CLI rồi chạy:

```bash
mvn -q package dependency:copy-dependencies -DincludeScope=runtime
./scripts/codex-flowproof mcp get flowproof
./scripts/codex-flowproof
```

Launcher truyền cấu hình cho phiên Codex CLI hiện tại. Với một MCP client khác,
cấu hình process Java tương đương:

```bash
java -cp "$PWD/target/classes:$PWD/target/dependency/*" io.flowproof.Main mcp "$PWD"
```

Các tool project, flow, callers, impact nhận đường dẫn module trong workspace.
trace nhận file JSONL và traceId. behavior_diff nhận hai snapshot. scenario_report
nhận thư mục run chứa report.txt. Dữ liệu tool tối đa 48.000 ký tự mỗi kết quả;
truy vấn đồ thị dùng depth 3. Chọn workspace chứa dữ liệu bạn muốn cung cấp cho
client. Server đọc các artifact có sẵn và không khởi động ứng dụng được phân tích.

Ví dụ sau khi chạy scenario verify: hỏi Codex “Dùng scenario_report đọc run tại
target/scenario-runs/<run-id> và giải thích tại sao dependency-down trả HTTP
503 mà vẫn PASS. Trích trace ID và số lần gọi recursive.” Đối chiếu câu trả lời
với report.txt theo ba tiêu chí: đúng status mong đợi/thực tế, đúng trace của case,
đúng số lần gọi method. Đây là kiểm tra truy xuất bằng chứng trên một fixture;
đánh giá chất lượng nhiều model cần bộ câu hỏi và lần chạy độc lập.

### Milestone 08 · Benchmark chi phí runtime agent

Từ root dự án trên Linux, dùng JDK 21 và Python 3:

```bash
mvn -q -f agent/pom.xml package
./scripts/benchmark-agent
```

Mỗi lần chạy tạo thư mục riêng dưới target/benchmark, chứa report.json, log
JVM và các recording. Ba vòng chạy đổi thứ tự baseline, method và branch để
mỗi chế độ xuất hiện một lần ở từng vị trí. Mỗi lượt khởi động JVM mới với
heap 64–128 MiB, warm-up 1.000 lần gọi rồi đo thêm 1.000 lần. Driver kiểm tra
checksum cho cả hai batch. `batch_ms` là thời gian batch thứ hai trong JVM;
`wall_ms` tính từ lúc tạo process đến khi JVM thoát, gồm cả startup và drain.
Kích thước trace tính cả hai batch. Mỗi trace method phải ghi đủ 4.000 event
enter/exit; chế độ branch ghi thêm 2.000 quyết định IF. Script kiểm tra số
đếm, mất event và summary trước khi kết thúc thành công.

Report lưu số đo từng lượt, median, phiên bản Java và hash agent. Đây là
microbenchmark của một method tính toán nhỏ trên một thread. Baseline có thể
được JIT inline. Ba lượt cho thấy chi phí trên fixture; đánh giá latency HTTP,
throughput hoặc tải nhiều thread cần workload riêng.

### JVM profiling agent bằng JDK Flight Recorder

Sau khi build agent, chạy `./scripts/profile-agent` từ repo (JDK có lệnh jfr,
Python 3). Mỗi lượt tạo thư mục mới trong target/profile chứa agent.jfr,
summary.txt, samples.json, profile.json, hash JAR, phiên bản Java và trace JSONL.
Script chạy 30 batch gồm 30.000 lần gọi cost, bật branch probe và kiểm tra đủ
30.000 enter, 30.000 exit, 30.000 branch cùng summary sạch. Queue 100.000 slot
được dùng riêng cho profile để giảm nguy cơ mất event. Đây là phép đo riêng
với benchmark thời gian dùng cấu hình agent mặc định.

profile.json nhóm trọng số mẫu allocation và số CPU sample theo frame FlowProof
gần nhất trên stack JFR thu được. Trọng số biểu thị ước lượng lượng cấp phát;
JFR có thể bỏ qua stack ngắn hoặc stack bị cắt. Không dùng các số này như heap
đang giữ hay thời gian CPU chính xác. Dùng cùng workload, JVM và tùy chọn khi
so hai build. Mở file agent.jfr bằng JDK Mission Control để xem stack gốc.

### Xem sơ đồ trace trong trình duyệt

Sau khi build CLI, xuất một trace đã ghi thành HTML tự chứa:

```bash
java -cp 'target/classes:target/dependency/*' io.flowproof.Main view target/runtime-demo/trace.jsonl target/trace-view.html
xdg-open target/trace-view.html
```

Chọn trace rồi mở từng nút để xem chữ ký, span cha và các method con.
Thời gian trên nút bao gồm thời gian của các lời gọi con. HTML chứa dữ liệu
runtime của recording và mở offline. Chọn tên file mới khi xuất lại.

## Lộ trình tích hợp giao diện

Mỗi milestone có một đầu ra trực quan dùng chung dữ liệu phân tích với CLI và MCP.
Các mục dưới đây là kế hoạch, ngoại trừ trace viewer đã có ở M03.

| Milestone | Đầu ra giao diện |
| --- | --- |
| 01 · Static Analysis | Tìm class và method, xem chữ ký và vị trí trong source. |
| 02 · Flow Explorer | Chọn endpoint, xem sơ đồ caller/callee, nhận biết cạnh qua interface và lời gọi chưa phân giải. |
| 03 · Runtime Tracing | Đã có cây span offline, chọn trace và mở nút để xem thời gian, overload và exception. |
| 04 · Behavior Analysis | Chồng số lần gọi quan sát được lên sơ đồ tĩnh, xem bằng chứng của từng cạnh. |
| 05 · Change Intelligence | Đánh dấu method đã sửa, endpoint có thể bị ảnh hưởng và chênh lệch giữa hai snapshot. |
| 06 · Scenario Engine | Xem từng case, kỳ vọng, kết quả HTTP, PASS/FAIL và mở trace tương ứng. |
| 07 · MCP & AI | Từ kết quả tool, định vị cùng session, trace hoặc method trên giao diện để đối chiếu câu trả lời AI. |
| 08 · Performance | So sánh các lần benchmark theo workload, thời gian, kích thước trace và số event mất. |

**Đợt triển khai kế tiếp: sơ đồ endpoint và lớp bằng chứng runtime (M02–04).**
Chọn endpoint để mở cây tĩnh; chọn thêm một trace cùng luồng để đối chiếu cạnh
theo chữ ký caller/callee. Giữ nhãn văn bản riêng cho cạnh quan sát được, cạnh
tĩnh chưa quan sát trong trace đã chọn và cạnh chưa phân giải. Khi chọn cạnh,
hiện vị trí gọi trong source hoặc lý do chưa phân giải, cùng span ID và số lần
gọi nếu có bằng chứng runtime. Nghiệm thu trên một HTTP fixture có hai kịch bản
đi qua các nhánh khác nhau: đổi trace phải đổi số đếm và giữ nguyên cây tĩnh.

### Sơ đồ endpoint với trace

```bash
java -cp 'target/classes:target/dependency/*' io.flowproof.Main endpoint-view \
  <module-Maven> <recording.jsonl> <file-moi.html>
```

Mở HTML offline, chọn endpoint và trace có handler khớp chữ ký. Bấm cạnh để xem
biểu thức, vị trí source và span ID. Có thể mở sâu từng method. Sơ đồ dùng
module hiện tại, nhận diện endpoint Spring và các đích khả dĩ qua interface.
Với HTTP fixture của Scenario Engine, truyền thêm `--scenario <scenario.json>`
để lấy route và liên kết HttpHandler. Nếu recording thiếu event hoặc công việc
chạy trên thread khác, một cạnh chưa quan sát vẫn có thể đã chạy. Các vị trí
gọi trùng cặp chữ ký chia sẻ số đếm. Chọn tên HTML mới cho mỗi lần xuất.

Mỗi lần chạy `scenario verify` xuất thêm **report.html** trong thư mục run.
Mở file bằng trình duyệt, chọn case và bấm method để xem chữ ký. Cột mong đợi
và thực tế dùng cùng dữ liệu với report.txt. HTML tự chứa cả response và trace.

### Chỉ mục dùng lại cho truy vấn tĩnh

CLI `endpoints`, `flow`, `callers` và các tool MCP `project`, `flow`,
`callers` dùng chung ProjectIndex. Lần đầu dựng graph của toàn bộ source đã
chọn và lưu JSON gzip. Các truy vấn tiếp theo chỉ kiểm tra input và đọc graph
khi log hiện `Index HIT`. Đổi filter, độ sâu hoặc endpoint có thể dùng lại
cùng index. Lần dựng đầu có thể lâu hơn truy vấn giới hạn phạm vi trước đây.

Mặc định CLI dùng `target/project-index` trong thư mục chạy; launcher Codex
dùng thư mục này trong repo FlowProof. Có thể đặt `-Dflowproof.cache=/path/to/cache`
trước `-cp`. Module, source root, các JAR theo thứ tự, phiên bản Java, phiên bản
schema và nội dung file ảnh hưởng đến việc tái sử dụng. Khi source thay đổi, CLI parse lại module và lấy metadata, cảnh báo khai báo
từ source mới. Nếu phần ngoài thân method và tập chữ ký vẫn khớp, chỉ method
có nội dung hoặc vị trí thay đổi mới cần phân giải lại lời gọi. Log
`Index UPDATED` ghi số method dùng lại và số method xử lý lại. Thêm/xóa file,
đổi khai báo hoặc classpath, lỗi parse hay chữ ký trùng sẽ dẫn đến dựng lại
toàn bộ cạnh. Index v1 cũ được thay bằng lần dựng v2 riêng ở truy vấn đầu tiên. Tool MCP hiện dùng source chính và classpath trống;
CLI có thể tạo chỉ mục riêng với --classpath-file hoặc --source-root. File cache
chứa chữ ký và biểu thức từ source, nên lưu trong thư mục của người dùng.

Log cold build tách thời gian quét file, parse, xử lý khai báo và phân giải
lời gọi. Log query gồm tạo graph tra cứu, render và ghi log. Cảnh báo phân
tích hiện tính trên toàn module; đặc biệt, số call chưa phân giải của lệnh
callers là tổng toàn chỉ mục. Khi thay đổi logic phân tích hoặc định dạng
serialization, tăng phiên bản index trong ProjectIndex trước khi phát hành.

Benchmark Alert tạo file `benchmark.html` trong thư mục run. Hai thẻ đối chiếu
từng kiểu sửa với lần quét sạch cùng input. Mở file bằng trình duyệt, hoặc
chạy `scripts/benchmark-report <thư-mục-run>` để dựng lại từ log và kết quả
đối chiếu đã lưu. Run cũ thiếu bằng chứng được ghi “Chưa đối chiếu”.

### Trang chủ web local

Build CLI và mở trang chủ:

```bash
mvn -q compile dependency:copy-dependencies -DincludeScope=runtime
./scripts/flowproof-web --port 8766
```

Mở `http://127.0.0.1:8766/`, tìm `/recursive` trong module demo, chọn endpoint
rồi chọn case đã ghi. Trang ghép snapshot của scenario theo chữ ký handler.
Có thể thêm recording local với `--trace /path/to/trace.jsonl`.
Bấm một bước để xem caller, biểu thức, điều kiện và dòng source. Màu của
cạnh quan sát dựa trên span cha/con. Nhãn “Khớp mã HTTP ghi nhận” đối chiếu
mã trả về với phép gán trong source, chưa xác nhận dòng bytecode đã chạy.

Để đọc Alert, dùng classpath compile của module và source Kafka:

```bash
ALERT=/home/hiubeo/Documents/alert/alert-api
./scripts/flowproof-web --port 8766 --module "$ALERT/alert-api" \
  --source-root "$ALERT/alert-kafka/src/main/java" \
  --classpath-file /tmp/flowproof-alert-index-cp.txt
```

Tìm `report/create`. Server chỉ đọc source và JAR khi lập chỉ mục.
Mục **Kịch bản, baseline & benchmark** mở danh mục tại `/tools`.
Chọn Kịch bản để xem báo cáo của run, hoặc Sơ đồ trace để mở cây ghi nhận trong
cùng recording. Run cũ dùng report.txt nếu chưa có report.html. Benchmark
chưa có HTML mở dữ liệu JSON nếu có. Bấm Back của trình duyệt để chọn run khác.
Server chỉ lắng nghe loopback. Dùng Ctrl+C khi chạy trong terminal để dừng.

Trong danh mục công cụ, chọn **Phân tích request** trên một run có report.html để đổi
case, mở từng span đệ quy và đối chiếu HTTP, body và method ngay cùng màn hình.
Với run chỉ còn report.txt, trang chủ hiển thị báo cáo văn bản.

### Web · Từ Git diff đến kiểm chứng request

```bash
./scripts/flowproof-web --port 8767 --module /path/to/maven-module --scenario /path/to/trusted-scenario.json
```

Chạy từ root FlowProof sau khi build CLI, agent và classes của fixture. Có thể
lặp --scenario cho nhiều fixture có tên khác nhau. Mặc định module là demo kèm source fixture,
scenario là demo/scenarios/recursive.json. Server dùng bản classes đã biên dịch
của scenario; sau khi sửa Java cần build lại classes trước khi chạy verify.

Trong danh mục công cụ, chọn run và baseline rồi bấm **So sánh**. Mở từng case để xem
HTTP/body, số lần gọi, cạnh, exception, branch và thứ tự entry trước/sau.
Case mới, case thiếu và recording thiếu bằng chứng có nhãn riêng. Hai run phải
cùng tên scenario và route; người dùng kiểm tra đầu vào và môi trường tương đương.
Số đếm nhánh dùng định danh bytecode, có thể thay đổi khi biên dịch lại.

**Xem ảnh hưởng Git** đối chiếu module đã cấu hình với HEAD, hiển thị caller
và endpoint tiềm năng. Bấm method để xem case trong run hiện tại từng ghi
nhận chữ ký đó. **Chạy kịch bản** chạy một cấu hình local đã đăng ký và mở
báo cáo mới. Quay lại lịch sử để so sánh; baseline mặc định sau khi chạy là
run được chọn ngay trước đó. Danh sách diff dùng báo cáo HTML có dữ liệu cấu
trúc. Các báo cáo văn bản cũ vẫn mở được qua lịch sử.
