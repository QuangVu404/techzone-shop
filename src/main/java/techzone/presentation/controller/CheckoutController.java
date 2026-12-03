package techzone.presentation.controller;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import techzone.application.service.CartNotFoundException;
import techzone.application.service.CartUseCase;
import techzone.application.service.CheckoutAccessDeniedException;
import techzone.application.service.CheckoutResult;
import techzone.application.service.CheckoutUseCase;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.customer.Customer;
import techzone.domain.customer.FullName;
import techzone.domain.order.OrderItem;
import techzone.domain.order.OrderStatus;
import techzone.domain.order.Payment;
import techzone.domain.order.PaymentMethod;
import techzone.domain.order.SalesOrder;
import techzone.domain.order.ShippingContact;
import techzone.infrastructure.CustomerRepository;

/**
 * Resolve customerId from the authenticated UserAccount authSubject through CustomerRepository. Accept a structured ShippingContact and canonical PaymentMethod. An address-book entry must belong to the registered customer.
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class CheckoutController {
	private final CheckoutUseCase _useCase;
	private final CartUseCase _cartUseCase;
	private final CustomerRepository _customerRepository;

	public CheckoutController(CheckoutUseCase useCase, CartUseCase cartUseCase,
			CustomerRepository customerRepository) {
		_useCase = useCase;
		_cartUseCase = cartUseCase;
		_customerRepository = customerRepository;
	}

	public CheckoutResult checkout(long aCustomerId, long aCartId, ShippingContact aShippingContact,
			PaymentMethod aPaymentMethod, BigDecimal aExpectedTotal, String aRequestKey) {
		return _useCase.checkout(aCustomerId, aCartId, aShippingContact, aPaymentMethod,
				aExpectedTotal, aRequestKey);
	}

	public SalesOrder viewOrder(long aCustomerId, long aOrderId) {
		return _useCase.viewOrder(aCustomerId, aOrderId);
	}

	@PostMapping(path = "/api/checkout", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<OrderView> checkout(Authentication authentication,
			@RequestHeader("Idempotency-Key") String requestKey, @RequestBody CheckoutRequest request) {
		Customer customer = authenticatedCustomer(authentication);
		ShoppingCart cart;
		try {
			cart = _cartUseCase.getExistingCurrentCart(customer.getCustomerId());
		} catch (CartNotFoundException exception) {
			throw new techzone.application.service.CheckoutConflictException("Customer has no current cart");
		}
		CheckoutResult result = checkout(customer.getCustomerId(), cart.getCartId(), request.toContact(),
				request.paymentMethod(), request.expectedTotal(), requestKey);
		OrderStatus status = result.getOrder().getOrderStatus();
		HttpStatus httpStatus = status == OrderStatus.PENDING_PAYMENT || status == OrderStatus.PENDING_REVIEW
				? HttpStatus.ACCEPTED : HttpStatus.OK;
		return ResponseEntity.status(httpStatus).body(OrderView.from(result.getOrder(), result.getNextAction()));
	}

	@GetMapping("/api/orders/{orderId}")
	public OrderView viewOrder(Authentication authentication, @PathVariable long orderId) {
		Customer customer = authenticatedCustomer(authentication);
		CheckoutResult result = _useCase.viewPaymentContinuation(customer.getCustomerId(), orderId);
		return OrderView.from(result.getOrder(), result.getNextAction());
	}

	private Customer authenticatedCustomer(Authentication authentication) {
		if (authentication == null || !authentication.isAuthenticated()) {
			throw new CheckoutAccessDeniedException("An authenticated subject is required");
		}
		Customer customer = _customerRepository.findByAuthSubject(authentication.getName());
		if (customer == null) {
			throw new CheckoutAccessDeniedException("Authenticated subject is not an ACTIVE customer");
		}
		return customer;
	}

	public record CheckoutRequest(ShippingContactRequest shippingContact, RecipientNameRequest recipientName,
			PaymentMethod paymentMethod, BigDecimal expectedTotal) {
		public CheckoutRequest {
			if (shippingContact == null || recipientName == null || paymentMethod == null || expectedTotal == null) {
				throw new IllegalArgumentException("shippingContact, recipientName, paymentMethod and expectedTotal are required");
			}
		}
		ShippingContact toContact() {
			if (shippingContact == null) {
				throw new IllegalArgumentException("shippingContact is required");
			}
			if (recipientName == null) {
				throw new IllegalArgumentException("recipientName is required");
			}
			FullName name = new FullName(0, recipientName.displayName(), recipientName.familyName(),
					recipientName.middleName(), recipientName.givenName());
			return new ShippingContact(0, shippingContact.phoneNumber(), shippingContact.addressLine(),
					shippingContact.ward(), shippingContact.district(), shippingContact.provinceOrCity(),
					shippingContact.postalCode(), shippingContact.countryCode(),
					shippingContact.deliveryInstructions(), name);
		}
	}

	public record ShippingContactRequest(String phoneNumber, String addressLine, String ward, String district,
			String provinceOrCity, String postalCode, String countryCode, String deliveryInstructions) {
		public ShippingContactRequest {
			requireText(phoneNumber, "shippingContact.phoneNumber");
			requireText(addressLine, "shippingContact.addressLine");
			requireText(countryCode, "shippingContact.countryCode");
		}
	}

	public record RecipientNameRequest(String displayName, String familyName, String middleName,
			String givenName) {
		public RecipientNameRequest { requireText(displayName, "recipientName.displayName"); }
	}

	private static void requireText(String value, String field) {
		if (FullName.isBlank(value)) throw new IllegalArgumentException(field + " is required");
	}

	public record OrderView(long orderId, String orderNumber, String status, BigDecimal totalAmount,
			BigDecimal taxAmount, Instant createdAt, long cartId, String paymentMethod,
			ShippingView shippingContact, List<OrderItemView> items, PaymentView payment, String nextAction, String continuationStatus) {
		static OrderView from(SalesOrder order, String nextAction) {
			Payment payment = order.getPayments().isEmpty() ? null : order.getPayments().getFirst();
			return new OrderView(order.getOrderId(), order.getOrderNumber(), order.getOrderStatus().name(),
					order.getTotalAmount(), order.getTaxAmount(), order.getCreatedAt(), order.getCartId(),
					order.getCheckoutPaymentMethod().name(), ShippingView.from(order.getShippingContact()),
					order.getItems().stream().map(OrderItemView::from).toList(),
					payment == null ? null : PaymentView.from(payment), nextAction, new CheckoutResult(order,nextAction).getContinuationStatus());
		}
	}

	public record ShippingView(RecipientNameView recipientName, String phoneNumber, String addressLine,
			String ward, String district, String provinceOrCity, String postalCode, String countryCode,
			String deliveryInstructions) {
		static ShippingView from(ShippingContact contact) {
			return new ShippingView(RecipientNameView.from(contact.getRecipientName()), contact.getPhoneNumber(),
					contact.getAddressLine(), contact.getWard(), contact.getDistrict(), contact.getProvinceOrCity(),
					contact.getPostalCode(), contact.getCountryCode(), contact.getDeliveryInstructions());
		}
	}

	public record RecipientNameView(String displayName, String familyName, String middleName,
			String givenName) {
		static RecipientNameView from(FullName name) {
			return new RecipientNameView(name.getDisplayName(), name.getFamilyName(), name.getMiddleName(),
					name.getGivenName());
		}
	}

	public record OrderItemView(long orderItemId, long variantId, String sku, String variantName,
			int quantity, BigDecimal unitPrice, BigDecimal discountAmount, BigDecimal lineTotal) {
		static OrderItemView from(OrderItem item) {
			return new OrderItemView(item.getOrderItemId(), item.getVariant().getVariantId(),
					item.getVariant().getSku(), item.getVariant().getVariantName(), item.getQuantity(),
					item.getUnitPrice(), item.getDiscountAmount(), item.getLineTotal());
		}
	}

	public record PaymentView(long paymentId, String method, String status, BigDecimal amount) {
		static PaymentView from(Payment payment) {
			return new PaymentView(payment.getPaymentId(), payment.getPaymentMethod().name(),
					payment.getPaymentStatus().name(), payment.getAmount());
		}
	}
}
