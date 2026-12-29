package dev.dacruz.storefront.cart;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.dacruz.storefront.age.AgeGate;
import dev.dacruz.storefront.cart.dto.AddItemRequest;
import dev.dacruz.storefront.cart.dto.CartView;
import dev.dacruz.storefront.cart.dto.UpdateItemRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/cart")
public class CartController {

    private final CartService cart;
    private final AgeGate ageGate;

    public CartController(CartService cart, AgeGate ageGate) {
        this.cart = cart;
        this.ageGate = ageGate;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CartView create() {
        return cart.createCart();
    }

    @GetMapping("/{cartToken}")
    public CartView get(@PathVariable String cartToken) {
        return cart.get(cartToken);
    }

    @PostMapping("/{cartToken}/items")
    public CartView addItem(@PathVariable String cartToken, @Valid @RequestBody AddItemRequest request,
            HttpServletRequest http) {
        return cart.addItem(cartToken, request.sku(), request.quantity(), ageGate.verifiedAge(http));
    }

    @PatchMapping("/{cartToken}/items/{sku}")
    public CartView updateItem(@PathVariable String cartToken, @PathVariable String sku,
            @Valid @RequestBody UpdateItemRequest request, HttpServletRequest http) {
        return cart.updateQuantity(cartToken, sku, request.quantity(), ageGate.verifiedAge(http));
    }

    @DeleteMapping("/{cartToken}/items/{sku}")
    public CartView removeItem(@PathVariable String cartToken, @PathVariable String sku) {
        return cart.removeItem(cartToken, sku);
    }
}
