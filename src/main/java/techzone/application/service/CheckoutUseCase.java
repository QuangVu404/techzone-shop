package techzone.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import techzone.domain.cart.CartItem;
import techzone.domain.cart.CartStatus;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.order.BankTransferPayment;
import techzone.domain.order.CardPayment;
import techzone.domain.order.CodPayment;
import techzone.domain.order.EWalletPayment;
import techzone.domain.order.GatewayPaymentResult;
import techzone.domain.order.GatewayPaymentState;
import techzone.domain.order.OrderItem;
import techzone.domain.order.OrderStatus;
import techzone.domain.order.Payment;
import techzone.domain.order.PaymentMethod;
import techzone.domain.order.PaymentStatus;
import techzone.domain.order.SalesOrder;
import techzone.domain.order.ShippingContact;
import techzone.infrastructure.CartRepository;
import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.InventoryRepository;
import techzone.infrastructure.OrderRepository;
import techzone.infrastructure.PaymentGateway;

/**
 * UC-04 resolves the verified ACTIVE account and cart owner before looking up an order by customer and request key. Recompute a replay using the stored fingerprint version and the submitted cart, contact, method and expected total. Cart state and revalidation of stock and price apply to new checkouts. Commit the order, cart lock, holds and payment attempt before invoking the provider. The shared UTC hold deadline is 15 minutes after checkout starts. At or after expiry or after an earlier terminal transition, retain provider observations for review without mutating any other checkout or cart lock.
 */
@Service
public class CheckoutUseCase {
	private static final String FINGERPRINT_VERSION = "v1";
	private static final BigDecimal ZERO_MONEY = new BigDecimal("0.00");

	private final OrderRepository _orderRepository;
	private final InventoryRepository _inventoryRepository;
	private final CartRepository _cartRepository;
	private final CatalogRepository _catalogRepository;
	private final PaymentGateway _paymentGateway;
	private final TransactionTemplate checkoutTransaction;
	private final TransactionTemplate readTransaction;

	public CheckoutUseCase(OrderRepository orderRepository, InventoryRepository inventoryRepository,
			CartRepository cartRepository, CatalogRepository catalogRepository, PaymentGateway paymentGateway,
			PlatformTransactionManager transactionManager) {
		_orderRepository = orderRepository;
		_inventoryRepository = inventoryRepository;
		_cartRepository = cartRepository;
		_catalogRepository = catalogRepository;
		_paymentGateway = paymentGateway;
		checkoutTransaction = new TransactionTemplate(transactionManager);
		checkoutTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		readTransaction = new TransactionTemplate(transactionManager);
		readTransaction.setReadOnly(true);
		readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		readTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	public CheckoutResult checkout(long aCustomerId, long aCartId, ShippingContact aShippingContact,
			PaymentMethod aPaymentMethod, BigDecimal aExpectedTotal, String aRequestKey) {
		requirePositive(aCustomerId, "customerId");
		requirePositive(aCartId, "cartId");
		ShippingContact contact = Objects.requireNonNull(aShippingContact, "shippingContact");
		PaymentMethod method = Objects.requireNonNull(aPaymentMethod, "paymentMethod");
		BigDecimal expectedTotal = money(aExpectedTotal, "expectedTotal");
		String requestKey = requestKey(aRequestKey);

		SalesOrder saved = _orderRepository.findByCustomerAndRequestKey(aCustomerId, requestKey);
		if (saved != null) {
			return matchingReplay(saved, aCartId, contact, method, expectedTotal);
		}

		PreparedCheckout prepared;
		try {
			prepared = checkoutTransaction.execute(status -> prepareCheckout(aCustomerId, aCartId, contact,
					method, expectedTotal, requestKey));
		} catch (DataIntegrityViolationException uniquenessRace) {
			SalesOrder winner = _orderRepository.findByCustomerAndRequestKey(aCustomerId, requestKey);
			if (winner != null) {
				return matchingReplay(winner, aCartId, contact, method, expectedTotal);
			}
			throw uniquenessRace;
		}
		if (prepared == null) {
			throw new IllegalStateException("Checkout transaction returned no result");
		}
		if (!prepared.created()) {
			return matchingReplay(prepared.order(), aCartId, contact, method, expectedTotal);
		}

		Payment attempt = prepared.payment();
		GatewayPaymentResult gatewayResult = _paymentGateway.initiatePayment(prepared.order().getOrderId(),
				attempt.getAmount(), attempt.getProviderKey(), attempt.getPaymentMethod());
		if (gatewayResult == null) {
			gatewayResult = new GatewayPaymentResult(0, GatewayPaymentState.UNKNOWN,
					attempt.getPaymentMethod(), null, null, Instant.now(), null, null, null);
		}
		SalesOrder applied = applyPaymentResult(prepared.order().getOrderId(), attempt.getProviderKey(),
				gatewayResult);
		return continuationFor(applied);
	}

	/** Reload after provider I/O; no database transaction/row lock spans this read-only provider call. */
	public CheckoutResult viewPaymentContinuation(long customerId, long orderId) {
		return continuationFor(viewOrder(customerId, orderId));
	}

	private CheckoutResult continuationFor(SalesOrder saved) {
		SalesOrder current = checkoutTransaction.execute(status -> continuationCandidate(saved.getOrderId()));
		if (current == null) return new CheckoutResult(requireOrder(saved.getOrderId()), null);
		Payment attempt = currentPayment(current);
		PaymentGateway.Continuation action;
		try {
			action = _paymentGateway.lookupContinuation(current.getOrderId(), attempt.getProviderKey(), attempt.getPaymentMethod());
		} catch (RuntimeException unavailable) {
			action = null;
		}
		PaymentGateway.Continuation result = action;
		return checkoutTransaction.execute(status -> {
			SalesOrder latest = continuationCandidate(saved.getOrderId());
			if (latest == null) return new CheckoutResult(requireOrder(saved.getOrderId()), null);
			Payment now = currentPayment(latest);
			boolean usable = result != null && result.expiresAt() != null && Instant.now().isBefore(result.expiresAt())
					&& result.nextAction() != null && !result.nextAction().isBlank()
					&& now.getPaymentId() == attempt.getPaymentId();
			return new CheckoutResult(latest, usable ? result.nextAction() : null);
		});
	}

	private SalesOrder continuationCandidate(long id) {
		SalesOrder order = _orderRepository.findByIdForUpdate(id);
		if (order == null) throw new CheckoutNotFoundException("Order was not found");
		if (order.getOrderStatus() != OrderStatus.PENDING_PAYMENT) return null;
		LockedCheckout locked = lockCheckout(order, Instant.now());
		Payment attempt = currentPayment(order);
		return locked.ownsCartLock() && locked.reservations().allRequiredHeld() && !locked.reservations().expired()
				&& (attempt.getPaymentStatus() == PaymentStatus.PENDING || attempt.getPaymentStatus() == PaymentStatus.AUTHORIZED)
				? order : null;
	}

	public SalesOrder viewOrder(long aCustomerId, long aOrderId) {
		requirePositive(aCustomerId, "customerId");
		requirePositive(aOrderId, "orderId");
		return readTransaction.execute(status -> {
			SalesOrder order = _orderRepository.findById(aOrderId);
			if (order == null || order.getCustomer().getCustomerId() != aCustomerId)
				throw new CheckoutNotFoundException("Order was not found for the authenticated customer");
			return order;
		});
	}

	public SalesOrder findNextPendingCheckout(long aAfterOrderId) {
		if (aAfterOrderId < 0) {
			throw new IllegalArgumentException("afterOrderId must not be negative");
		}
		return _orderRepository.findNextPendingCheckout(aAfterOrderId);
	}

	public Long findNextPendingCheckoutId(long afterOrderId) {
		if (afterOrderId < 0) throw new IllegalArgumentException("afterOrderId must not be negative");
		return _orderRepository.findNextPendingCheckoutId(afterOrderId);
	}

	public SalesOrder reconcile(long aOrderId) {
		requirePositive(aOrderId, "orderId");
		try (OrderRepository.ReconciliationLock reconciliationLock =
				_orderRepository.tryAcquireReconciliationLock(aOrderId)) {
			if (reconciliationLock == null) {
				return requireOrder(aOrderId);
			}
			SalesOrder pending = _orderRepository.findPendingCheckout(aOrderId);
			if (pending == null) {
				return requireOrder(aOrderId);
			}

			expireCheckout(aOrderId, Instant.now());
			pending = _orderRepository.findPendingCheckout(aOrderId);
			if (pending == null) {
				return requireOrder(aOrderId);
			}
			Payment attempt = currentPayment(pending);
			GatewayPaymentResult lookup = normalizeGatewayResult(
					_paymentGateway.lookupPayment(aOrderId, attempt.getProviderKey(), attempt.getPaymentMethod()),
					attempt.getPaymentMethod());
			if (lookup.getState() != GatewayPaymentState.NOT_FOUND) {
				return applyPaymentResult(aOrderId, attempt.getProviderKey(), lookup);
			}

			RetryAttempt retry = checkoutTransaction.execute(status -> recordNotFoundAndPrepareRetry(
					aOrderId, attempt.getProviderKey(), lookup, Instant.now()));
			if (retry == null) {
				return requireOrder(aOrderId);
			}
			GatewayPaymentResult retryResult = normalizeGatewayResult(
					_paymentGateway.initiatePayment(retry.orderId(), retry.amount(), retry.providerKey(), retry.method()),
					retry.method());
			return applyPaymentResult(retry.orderId(), retry.providerKey(), retryResult);
		}
	}

	public SalesOrder applyPaymentResult(long aOrderId, String aProviderKey, GatewayPaymentResult aResult) {
		requirePositive(aOrderId, "orderId");
		String providerKey = requestKey(aProviderKey);
		GatewayPaymentResult result = Objects.requireNonNull(aResult, "result");
		boolean confirmCardAuthorization = _paymentGateway.confirmsOrderOnCardAuthorization();
		Instant appliedAt = Instant.now();
		SalesOrder applied = checkoutTransaction.execute(status -> applyPaymentResultLocked(aOrderId,
				providerKey, result, confirmCardAuthorization, appliedAt));
		if (applied == null) {
			throw new IllegalStateException("Payment result transaction returned no order");
		}
		return applied;
	}

	public SalesOrder expireCheckout(long aOrderId, Instant aAt) {
		requirePositive(aOrderId, "orderId");
		Instant at = Objects.requireNonNull(aAt, "at");
		SalesOrder expired = checkoutTransaction.execute(status -> expireCheckoutLocked(aOrderId, at));
		if (expired == null) {
			throw new IllegalStateException("Expiry transaction returned no order");
		}
		return expired;
	}

	private SalesOrder expireCheckoutLocked(long orderId, Instant at) {
		SalesOrder order = _orderRepository.findByIdForUpdate(orderId);
		if (order == null) {
			throw new CheckoutNotFoundException("Order was not found: " + orderId);
		}
		if (!isPendingOrder(order)) {
			return order;
		}
		Payment attempt = currentPayment(order);
		LockedCheckout checkout = lockCheckout(order, at);
		at = checkout.checkedAt();
		if (!checkout.reservations().expired()) {
			return order;
		}
		if (checkout.ownsCartLock() && checkout.reservations().hasRemainingHeld()) {
			_inventoryRepository.releaseReservation(orderId);
			checkout.cart().reopenAfterFailedCheckout(at);
			_cartRepository.save(checkout.cart());
		}
		markUnknownIfMutable(attempt);
		order.markPendingReview();
		_orderRepository.savePaymentOutcome(order, attempt);
		return order;
	}

	private RetryAttempt recordNotFoundAndPrepareRetry(long orderId, String providerKey,
			GatewayPaymentResult lookup, Instant at) {
		SalesOrder order = _orderRepository.findByIdForUpdate(orderId);
		if (order == null) {
			throw new CheckoutNotFoundException("Order was not found: " + orderId);
		}
		Payment attempt = paymentByProviderKey(order, providerKey);
		if (attempt == null) {
			throw new CheckoutConflictException("Provider key does not identify an attempt of order " + orderId);
		}
		if (lookup.getMethod() != attempt.getPaymentMethod()) {
			throw new CheckoutConflictException("Gateway lookup method does not match the saved payment attempt");
		}
		_orderRepository.appendGatewayResult(attempt.getPaymentId(), lookup);
		Payment currentAttempt = currentPayment(order);
		if (attempt.getPaymentId() != currentAttempt.getPaymentId()) {
			applyEvidence(attempt, lookup, _paymentGateway.confirmsOrderOnCardAuthorization());
			if (isPendingOrder(order)) {
				order.markPendingReview();
				_orderRepository.savePaymentOutcome(order, attempt);
			}
			return null;
		}
		if (!isPendingOrder(order)) {
			return null;
		}

		LockedCheckout checkout = lockCheckout(order, at);
		at = checkout.checkedAt();
		boolean eligible = checkout.ownsCartLock() && checkout.reservations().allRequiredHeld()
				&& !checkout.reservations().expired();
		if (eligible) {
			return new RetryAttempt(orderId, attempt.getAmount(), providerKey, attempt.getPaymentMethod());
		}

		applyEvidence(attempt, lookup, _paymentGateway.confirmsOrderOnCardAuthorization());
		if (checkout.reservations().expired() && checkout.ownsCartLock()
				&& checkout.reservations().hasRemainingHeld()) {
			_inventoryRepository.releaseReservation(orderId);
			checkout.cart().reopenAfterFailedCheckout(at);
			_cartRepository.save(checkout.cart());
		}
		order.markPendingReview();
		_orderRepository.savePaymentOutcome(order, attempt);
		return null;
	}

	private SalesOrder applyPaymentResultLocked(long orderId, String providerKey,
			GatewayPaymentResult result, boolean confirmCardAuthorization, Instant appliedAt) {
		SalesOrder order = _orderRepository.findByIdForUpdate(orderId);
		if (order == null) {
			throw new CheckoutNotFoundException("Order was not found: " + orderId);
		}
		Payment attempt = paymentByProviderKey(order, providerKey);
		if (attempt == null) {
			throw new CheckoutConflictException("Provider key does not identify an attempt of order " + orderId);
		}
		if (result.getMethod() != attempt.getPaymentMethod()) {
			throw new CheckoutConflictException("Gateway result method does not match the saved payment attempt");
		}
		Payment currentAttempt = order.getPayments().getLast();
		_orderRepository.appendGatewayResult(attempt.getPaymentId(), result);
		if (attempt.getPaymentId() != currentAttempt.getPaymentId()) {
			applyEvidence(attempt, result, confirmCardAuthorization);
			if (isPendingOrder(order)) {
				order.markPendingReview();
				_orderRepository.savePaymentOutcome(order, attempt);
			}
			return order;
		}

		if (!isPendingOrder(order)) {
			return order;
		}

		LockedCheckout checkout = lockCheckout(order, appliedAt);
		appliedAt = checkout.checkedAt();
		boolean activeCheckout = checkout.ownsCartLock()
				&& checkout.reservations().allRequiredHeld() && !checkout.reservations().expired();

		EvidenceDecision decision = applyEvidence(attempt, result, confirmCardAuthorization);
		if (!activeCheckout) {
			if (checkout.reservations().expired() && checkout.ownsCartLock()
					&& checkout.reservations().hasRemainingHeld()) {
				_inventoryRepository.releaseReservation(orderId);
				checkout.cart().reopenAfterFailedCheckout(appliedAt);
				_cartRepository.save(checkout.cart());
			}
			order.markPendingReview();
			_orderRepository.savePaymentOutcome(order, attempt);
			return order;
		}

		switch (decision) {
			case VERIFIED_SUCCESS -> {
				order.confirm();
				checkout.cart().finishCheckout(appliedAt);
				_cartRepository.save(checkout.cart());
			}
			case DEFINITIVE_DECLINE -> {
				order.cancel();
				_inventoryRepository.releaseReservation(orderId);
				checkout.cart().reopenAfterFailedCheckout(appliedAt);
				_cartRepository.save(checkout.cart());
			}
			case INCONCLUSIVE -> order.markPendingReview();
			case AWAITING_PROVIDER -> {
				// PENDING_PAYMENT stays distinct from PENDING_REVIEW; never downgrade a review.
			}
		}
		_orderRepository.savePaymentOutcome(order, attempt);
		return order;
	}

	private LockedCheckout lockCheckout(SalesOrder order, Instant at) {
		ShoppingCart cart = _cartRepository.findByIdForUpdate(order.getCartId());
		if (cart == null) {
			throw new IllegalStateException("Checkout cart disappeared for order " + order.getOrderId());
		}
		InventoryRepository.CheckoutReservationState reservations =
				_inventoryRepository.lockCheckoutReservations(order.getOrderId(), at);
		List<Long> possibleOwners = _orderRepository.findPendingHeldCheckoutOrderIds(order.getCartId());
		// Sampling before acquiring a row lock admits confirmations/retries after expiry.
		// Retain an explicitly supplied future expiry scan instant, but never use a stale past instant.
		Instant evaluatedAt = Instant.now();
		if (at.isAfter(evaluatedAt)) evaluatedAt = at;
		reservations = new InventoryRepository.CheckoutReservationState(reservations.hasReservations(),
				reservations.hasRemainingHeld(), reservations.allRequiredHeld(), reservations.expiresAt(),
				reservations.expiresAt() == null || !evaluatedAt.isBefore(reservations.expiresAt()));
		boolean ownsCartLock = cart.getCartStatus() == CartStatus.CHECKOUT_PENDING
				&& possibleOwners.size() == 1 && possibleOwners.getFirst() == order.getOrderId();
		return new LockedCheckout(cart, reservations, ownsCartLock, evaluatedAt);
	}

	private SalesOrder requireOrder(long orderId) {
		SalesOrder order = _orderRepository.findById(orderId);
		if (order == null) {
			throw new CheckoutNotFoundException("Order was not found: " + orderId);
		}
		return order;
	}

	private static Payment currentPayment(SalesOrder order) {
		if (order.getPayments().isEmpty()) {
			throw new IllegalStateException("Saved checkout has no payment attempt");
		}
		return order.getPayments().getLast();
	}

	private static GatewayPaymentResult normalizeGatewayResult(GatewayPaymentResult result,
			PaymentMethod method) {
		return result == null ? new GatewayPaymentResult(0, GatewayPaymentState.UNKNOWN, method,
				null, null, Instant.now(), null, null, null) : result;
	}

	private static EvidenceDecision applyEvidence(Payment attempt, GatewayPaymentResult result,
			boolean confirmCardAuthorization) {
		return switch (result.getState()) {
			case CAPTURED -> applyCardCapture(attempt, result);
			case AUTHORIZED -> applyCardAuthorization(attempt, result, confirmCardAuthorization);
			case CONFIRMED -> applyMethodConfirmation(attempt, result);
			case DECLINED -> applyDecline(attempt, result);
			case PENDING -> EvidenceDecision.AWAITING_PROVIDER;
			case UNKNOWN, NOT_FOUND -> {
				markUnknownIfMutable(attempt);
				yield EvidenceDecision.INCONCLUSIVE;
			}
		};
	}

	private static EvidenceDecision applyCardCapture(Payment attempt, GatewayPaymentResult result) {
		if (!(attempt instanceof CardPayment card) || !hasVerifiedAmountAndReference(attempt, result)
				|| !referenceMatchesAttempt(attempt, result)) {
			markUnknownIfMutable(attempt);
			return EvidenceDecision.INCONCLUSIVE;
		}
		card.recordCapture(result.getProviderReference(), result.getObservedAt());
		return EvidenceDecision.VERIFIED_SUCCESS;
	}

	private static EvidenceDecision applyCardAuthorization(Payment attempt, GatewayPaymentResult result,
			boolean confirmCardAuthorization) {
		if (!(attempt instanceof CardPayment card) || !hasVerifiedAmountAndReference(attempt, result)
				|| !referenceMatchesAttempt(attempt, result)) {
			markUnknownIfMutable(attempt);
			return EvidenceDecision.INCONCLUSIVE;
		}
		card.recordAuthorization(result.getProviderReference(), result.getObservedAt());
		return confirmCardAuthorization ? EvidenceDecision.VERIFIED_SUCCESS
				: EvidenceDecision.AWAITING_PROVIDER;
	}

	private static EvidenceDecision applyMethodConfirmation(Payment attempt, GatewayPaymentResult result) {
		if (!hasVerifiedAmountAndReference(attempt, result) || !referenceMatchesAttempt(attempt, result)) {
			markUnknownIfMutable(attempt);
			return EvidenceDecision.INCONCLUSIVE;
		}
		if (attempt instanceof BankTransferPayment transfer) {
			if (isBlank(result.getTransferReference()) || !transfer.matchTransfer(
					result.getProviderReference(), result.getTransferReference(),
					result.getConfirmedAmount(), result.getObservedAt())) {
				markUnknownIfMutable(attempt);
				return EvidenceDecision.INCONCLUSIVE;
			}
			return transfer.canConfirmOrder() ? EvidenceDecision.VERIFIED_SUCCESS
					: EvidenceDecision.INCONCLUSIVE;
		}
		if (attempt instanceof EWalletPayment wallet) {
			if (isBlank(result.getWalletProvider())) {
				markUnknownIfMutable(attempt);
				return EvidenceDecision.INCONCLUSIVE;
			}
			wallet.recordConfirmation(result.getProviderReference(), result.getWalletProvider(),
					result.getObservedAt());
			return wallet.canConfirmOrder() ? EvidenceDecision.VERIFIED_SUCCESS
					: EvidenceDecision.INCONCLUSIVE;
		}
		if (attempt instanceof CodPayment cod) {
			cod.recordCollection(result.getProviderReference(), result.getObservedAt());
			return cod.canConfirmOrder() ? EvidenceDecision.VERIFIED_SUCCESS
					: EvidenceDecision.INCONCLUSIVE;
		}
		markUnknownIfMutable(attempt);
		return EvidenceDecision.INCONCLUSIVE;
	}

	private static EvidenceDecision applyDecline(Payment attempt, GatewayPaymentResult result) {
		if (!referenceMatchesAttempt(attempt, result)
				|| (attempt.getPaymentStatus() != PaymentStatus.PENDING
						&& attempt.getPaymentStatus() != PaymentStatus.UNKNOWN
						&& attempt.getPaymentStatus() != PaymentStatus.FAILED)) {
			return EvidenceDecision.INCONCLUSIVE;
		}
		attempt.recordFailure();
		return EvidenceDecision.DEFINITIVE_DECLINE;
	}

	private static boolean hasVerifiedAmountAndReference(Payment attempt, GatewayPaymentResult result) {
		return !isBlank(result.getProviderReference()) && result.getConfirmedAmount() != null
				&& result.getConfirmedAmount().compareTo(attempt.getAmount()) == 0;
	}

	private static boolean referenceMatchesAttempt(Payment attempt, GatewayPaymentResult result) {
		return attempt.getProviderReference() == null
				|| Objects.equals(attempt.getProviderReference(), result.getProviderReference());
	}

	private static void markUnknownIfMutable(Payment attempt) {
		if (attempt.getPaymentStatus() == PaymentStatus.PENDING
				|| attempt.getPaymentStatus() == PaymentStatus.UNKNOWN) {
			attempt.markOutcomeUnknown();
		}
	}

	private static Payment paymentByProviderKey(SalesOrder order, String providerKey) {
		return order.getPayments().stream()
				.filter(payment -> payment.getProviderKey().equals(providerKey))
				.findFirst().orElse(null);
	}

	private static boolean isPendingOrder(SalesOrder order) {
		return order.getOrderStatus() == OrderStatus.PENDING_PAYMENT
				|| order.getOrderStatus() == OrderStatus.PENDING_REVIEW;
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private enum EvidenceDecision {
		VERIFIED_SUCCESS,
		DEFINITIVE_DECLINE,
		AWAITING_PROVIDER,
		INCONCLUSIVE
	}

	private PreparedCheckout prepareCheckout(long customerId, long cartId, ShippingContact contact,
			PaymentMethod method, BigDecimal expectedTotal, String requestKey) {
		SalesOrder savedBeforeLock = _orderRepository.findByCustomerAndRequestKey(customerId, requestKey);
		if (savedBeforeLock != null) {
			assertReplayMatches(savedBeforeLock, cartId, contact, method, expectedTotal);
			return new PreparedCheckout(savedBeforeLock, firstPayment(savedBeforeLock), false);
		}

		ShoppingCart cart = _cartRepository.findByIdForUpdate(cartId);
		requireOwnedCart(cart, customerId, cartId);
		SalesOrder winnerAfterLock = _orderRepository.findByCustomerAndRequestKey(customerId, requestKey);
		if (winnerAfterLock != null) {
			assertReplayMatches(winnerAfterLock, cartId, contact, method, expectedTotal);
			return new PreparedCheckout(winnerAfterLock, firstPayment(winnerAfterLock), false);
		}
		if (cart.getCartStatus() != CartStatus.OPEN) {
			throw new CheckoutConflictException("Cart is not OPEN");
		}
		cart.getCustomer().requireConfirmationEmail();
		if (cart.getItems().isEmpty()) {
			throw new CheckoutConflictException("Cart is empty");
		}
		if (_orderRepository.hasPendingHeldCheckout(cartId)) {
			throw new CheckoutConflictException("Cart still has a pending checkout with live stock holds");
		}

		validateLiveCart(cart);
		BigDecimal actualTotal = money(cart.calculateSubtotal(), "cart total");
		if (actualTotal.compareTo(expectedTotal) != 0) {
			throw new CheckoutConflictException("Expected total does not match the current cart total");
		}
		_paymentGateway.validateNewPayment(method, actualTotal);

		Instant checkoutStartedAt = Instant.now();
		String fingerprint = fingerprint(FINGERPRINT_VERSION, cartId, contact, method, expectedTotal);
		SalesOrder order = new SalesOrder(0, null, OrderStatus.PENDING_PAYMENT, actualTotal, ZERO_MONEY,
				checkoutStartedAt, cartId, requestKey, fingerprint, method, cart.getCustomer(), contact);
		List<OrderItem> items = new ArrayList<>();
		for (CartItem cartItem : cart.getItems()) {
			items.add(new OrderItem(0, cartItem.getQuantity(), cartItem.getUnitPriceSnapshot(), ZERO_MONEY,
					order, cartItem.getVariant()));
		}
		order.replaceItems(items);
		_orderRepository.save(order);

		Payment payment = pendingPayment(method, order, actualTotal,
				_paymentGateway.prepareProviderKey("techzone-order-%d-attempt-1".formatted(order.getOrderId())));
		order.addPayment(payment);
		_orderRepository.savePayment(payment);

		Instant expiresAt = checkoutStartedAt.plus(15, ChronoUnit.MINUTES);
		if (!_inventoryRepository.reserveAtomically(order.getOrderId(), order.getItems(), expiresAt)) {
			throw new CheckoutConflictException("One or more cart lines no longer have enough sellable stock");
		}
		cart.beginCheckout(checkoutStartedAt);
		_cartRepository.save(cart);
		return new PreparedCheckout(order, payment, true);
	}

	private void validateLiveCart(ShoppingCart cart) {
		List<Long> variantIds = cart.getItems().stream()
				.map(item -> item.getVariant().getVariantId()).toList();
		for (CartItem item : cart.getItems()) {
			if (!item.getVariant().getProduct().isActive() || item.getVariant().getSku().isBlank()) {
				throw new CheckoutConflictException("Cart contains a missing or inactive SKU: "
						+ item.getVariant().getVariantId());
			}
			if (item.getVariant().effectivePrice().compareTo(item.getUnitPriceSnapshot()) != 0) {
				throw new CheckoutConflictException("Price changed for SKU " + item.getVariant().getSku());
			}
			int sellable = _inventoryRepository.findSellableQuantity(item.getVariant().getVariantId());
			if (sellable < item.getQuantity()) {
				throw new CheckoutConflictException("Insufficient stock for SKU " + item.getVariant().getSku());
			}
		}
		if (_catalogRepository.hasRejectedCompatibilityPair(variantIds)) {
			throw new CheckoutConflictException("Cart contains an explicitly rejected compatibility pair");
		}
	}

	private CheckoutResult matchingReplay(SalesOrder saved, long cartId, ShippingContact contact,
			PaymentMethod method, BigDecimal expectedTotal) {
		assertReplayMatches(saved, cartId, contact, method, expectedTotal);
		return continuationFor(saved);
	}

	private void assertReplayMatches(SalesOrder saved, long cartId, ShippingContact contact,
			PaymentMethod method, BigDecimal expectedTotal) {
		String stored = saved.getCheckoutFingerprint();
		int separator = stored.indexOf(':');
		if (separator <= 0) {
			throw new CheckoutConflictException("Stored checkout fingerprint has no supported version");
		}
		String version = stored.substring(0, separator);
		if (!FINGERPRINT_VERSION.equals(version)) {
			throw new CheckoutConflictException("Stored checkout fingerprint version is not supported: " + version);
		}
		String submitted = fingerprint(version, cartId, contact, method, expectedTotal);
		if (!MessageDigest.isEqual(stored.getBytes(StandardCharsets.UTF_8),
				submitted.getBytes(StandardCharsets.UTF_8))) {
			throw new CheckoutConflictException("Idempotency-Key was already used with different checkout data");
		}
	}

	private static Payment pendingPayment(PaymentMethod method, SalesOrder order, BigDecimal amount,
			String providerKey) {
		return switch (method) {
			case CARD -> new CardPayment(0, null, amount, PaymentStatus.PENDING, providerKey,
					null, null, order);
			case BANK_TRANSFER -> new BankTransferPayment(0, null, amount, PaymentStatus.PENDING,
					providerKey, null, null, null, order);
			case E_WALLET -> new EWalletPayment(0, null, amount, PaymentStatus.PENDING,
					providerKey, null, null, order);
			case COD -> new CodPayment(0, null, amount, PaymentStatus.PENDING,
					providerKey, null, order);
		};
	}

	private static Payment firstPayment(SalesOrder order) {
		if (order.getPayments().isEmpty()) {
			throw new IllegalStateException("Saved checkout has no payment attempt");
		}
		return order.getPayments().getFirst();
	}

	private static void requireOwnedCart(ShoppingCart cart, long customerId, long cartId) {
		if (cart == null) {
			throw new CheckoutConflictException("Cart not found: " + cartId);
		}
		if (cart.getCustomer().getCustomerId() != customerId) {
			throw new CheckoutAccessDeniedException("Cart does not belong to the authenticated customer");
		}
	}

	private static String fingerprint(String version, long cartId, ShippingContact contact,
			PaymentMethod method, BigDecimal expectedTotal) {
		StringBuilder canonical = new StringBuilder();
		field(canonical, "cartId", Long.toString(cartId));
		field(canonical, "recipient.displayName", contact.getRecipientName().getDisplayName());
		field(canonical, "recipient.familyName", contact.getRecipientName().getFamilyName());
		field(canonical, "recipient.middleName", contact.getRecipientName().getMiddleName());
		field(canonical, "recipient.givenName", contact.getRecipientName().getGivenName());
		field(canonical, "phoneNumber", contact.getPhoneNumber());
		field(canonical, "addressLine", contact.getAddressLine());
		field(canonical, "ward", contact.getWard());
		field(canonical, "district", contact.getDistrict());
		field(canonical, "provinceOrCity", contact.getProvinceOrCity());
		field(canonical, "postalCode", contact.getPostalCode());
		field(canonical, "countryCode", contact.getCountryCode());
		field(canonical, "deliveryInstructions", contact.getDeliveryInstructions());
		field(canonical, "paymentMethod", method.name());
		field(canonical, "expectedTotal", expectedTotal.setScale(2).toPlainString());
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
			return version + ":" + HexFormat.of().formatHex(digest);
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable", exception);
		}
	}

	private static void field(StringBuilder canonical, String name, String value) {
		canonical.append(name.length()).append(':').append(name).append('=');
		if (value == null) {
			canonical.append("-1:");
		} else {
			canonical.append(value.length()).append(':').append(value);
		}
		canonical.append(';');
	}

	private static BigDecimal money(BigDecimal value, String name) {
		BigDecimal amount = Objects.requireNonNull(value, name);
		if (amount.signum() < 0) {
			throw new IllegalArgumentException(name + " must not be negative");
		}
		try {
			amount = amount.setScale(2, RoundingMode.UNNECESSARY);
		} catch (ArithmeticException exception) {
			throw new IllegalArgumentException(name + " must have at most two decimal places", exception);
		}
		if (amount.precision() > 19) {
			throw new IllegalArgumentException(name + " exceeds the supported monetary range");
		}
		return amount;
	}

	private static String requestKey(String value) {
		String key = Objects.requireNonNull(value, "Idempotency-Key").trim();
		if (key.isEmpty() || key.length() > 255) {
			throw new IllegalArgumentException("Idempotency-Key must contain 1 to 255 characters");
		}
		return key;
	}

	private static void requirePositive(long value, String name) {
		if (value <= 0) {
			throw new IllegalArgumentException(name + " must be positive");
		}
	}

	private record PreparedCheckout(SalesOrder order, Payment payment, boolean created) {
	}

	private record LockedCheckout(ShoppingCart cart,
			InventoryRepository.CheckoutReservationState reservations, boolean ownsCartLock, Instant checkedAt) {
	}

	private record RetryAttempt(long orderId, BigDecimal amount, String providerKey, PaymentMethod method) {
	}
}
