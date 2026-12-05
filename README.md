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
