package orders;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/orders")
class OrderController {
    OrderService service;

    @GetMapping("/{id}")
    String get(long id) {
        return service.find(id);
    }
}
