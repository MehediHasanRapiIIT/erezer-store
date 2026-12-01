package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.OrderDTO;
import kn.org.deliverybackend.dto.OrderItemDTO;
import kn.org.deliverybackend.dto.OrderSummaryDTO;
import kn.org.deliverybackend.dto.order.OrderStatusUpdateRequestDTO;
import kn.org.deliverybackend.entity.Order;
import kn.org.deliverybackend.entity.OrderItem;
import kn.org.deliverybackend.entity.OrderStatusHistory;
import kn.org.deliverybackend.entity.Users;
import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.event.OrderStatusChangedEvent;
import kn.org.deliverybackend.exception.InvalidStockOperationException;
import kn.org.deliverybackend.exception.ResourceNotFoundException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import kn.org.deliverybackend.mapper.OrderItemMapper;
import kn.org.deliverybackend.mapper.OrderMapper;
import kn.org.deliverybackend.repository.OrderItemRepository;
import kn.org.deliverybackend.repository.OrderRepository;
import kn.org.deliverybackend.repository.OrderStatusHistoryRepository;
import kn.org.deliverybackend.repository.ProductRepository;
import kn.org.deliverybackend.repository.ProductImageRepository;
import kn.org.deliverybackend.repository.VariantRepository;
import kn.org.deliverybackend.entity.ProductImage;
import kn.org.deliverybackend.entity.Variant;
import java.util.Collection;
import java.util.Comparator;
import kn.org.deliverybackend.repository.UserRiderRepository;
import kn.org.deliverybackend.repository.UsersRepository;
import kn.org.deliverybackend.service.OrderHistoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import kn.org.deliverybackend.exception.InvalidRequestException;
import kn.org.deliverybackend.reporting.BusinessCalendar;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

@Service
@RequiredArgsConstructor
public class OrderHistoryServiceImpl implements OrderHistoryService {

    private final OrderRepository orderRepository;
    private final OrderStockRestorer stockRestorer;
    private final OrderItemRepository orderItemRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final UsersRepository usersRepository;
    private final UserRiderRepository userRiderRepository;
    private final ProductRepository productRepository;
    private final kn.org.deliverybackend.repository.PaymentRepository paymentRepository;
    private final kn.org.deliverybackend.repository.PaymentRefundRepository paymentRefundRepository;
    private final VariantRepository variantRepository;
    private final ProductImageRepository productImageRepository;
    private final OrderLinePicture linePicture;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final BusinessCalendar calendar;

    @Override
    @Transactional(readOnly = true)
    public List<OrderDTO> getOrderHistory(UUID userId) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        return orderRepository.findByClientId(userId)
                .stream()
                .map(order -> toHistoryDTO(order, user))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderDTO> getOrderHistoryPage(UUID userId, int page, int size) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        PageRequest pageable = PageRequest.of(Math.max(page, 0), kn.org.deliverybackend.util.SearchText.pageSize(size));
        return orderRepository.findHistoryForClient(userId, pageable).map(order -> toHistoryDTO(order, user));
    }

    /** One order as the customer's history shows it: items with product details, plus their name and phone. */
    private OrderDTO toHistoryDTO(Order order, Users user) {
        OrderDTO dto = orderMapper.toDTO(order);
        dto.setOrderItems(
                orderItemRepository.findByOrderId(order.getId())
                        .stream()
                        .map(this::toEnrichedItemDTO)
                        .collect(Collectors.toList())
        );
        dto.setCustomerName(buildName(user));
        dto.setCustomerPhone(user.getPhoneNumber());
        dto.setOrderStatus(OrderStatus.forCustomer(dto.getOrderStatus()));
        return dto;
    }

    @Override
    @Transactional(readOnly = true)
    public OrderDTO getOrderDetails(UUID userId, UUID orderId) {
        usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        OrderDTO dto = orderRepository.findByIdAndClientId(orderId, userId)
                .map(orderMapper::toDTO)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        // The shop's call check is not shown to the customer.
        dto.setOrderStatus(OrderStatus.forCustomer(dto.getOrderStatus()));
        if ("BKASH".equalsIgnoreCase(dto.getPaymentMethod())) {
            addBkash(dto, paymentRepository.findByOrderId(orderId), false);
            addRefunded(dto, orderId);
        }

        dto.setOrderItems(
                orderItemRepository.findByOrderId(orderId)
                        .stream()
                        .map(this::toEnrichedItemDTO)
                        .collect(Collectors.toList())
        );

        return dto;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderDTO> getOrdersPaged(int page, int size, String status, String excludeStatus,
                                         String fromDate, String toDate, String q, String payment) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        String statusParam = (status != null && !status.isBlank() && !status.equalsIgnoreCase("ALL"))
                ? status.toUpperCase() : null;
        // Active list hides finished orders (e.g. DELIVERED) which live in history.
        String excludeParam = (excludeStatus != null && !excludeStatus.isBlank())
                ? excludeStatus.toUpperCase() : null;
        String paymentParam = (payment != null && !payment.isBlank() && !payment.equalsIgnoreCase("ALL"))
                ? payment.trim().toUpperCase() : null;
        // "Cash" also covers COD, the code some early orders were saved with.
        String paymentAlias = "CASH".equals(paymentParam) ? "COD" : null;

        // Dates are shop days (Asia/Dhaka). Orders are stored in UTC, so each
        // day becomes its UTC window, and the end is exclusive.
        LocalDate firstDay = parseDay(fromDate);
        LocalDate lastDay = parseDay(toDate);
        String fromUtc = firstDay == null ? null : calendar.toUtcSql(firstDay);
        String toUtc = lastDay == null ? null : calendar.toUtcSql(lastDay.plusDays(1));

        // Order numbers are shown as "#1A2B3C4D"; the # is only decoration.
        String search = q == null ? "" : q.trim();
        if (search.startsWith("#")) search = search.substring(1).trim();
        String pattern = search.isEmpty() ? null
                : "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";

        return orderRepository.findOrdersFiltered(statusParam, excludeParam, paymentParam, paymentAlias,
                        fromUtc, toUtc, pattern, pageable)
                .map(this::toOrderDTOWithItems);
    }

    @Override
    @Transactional(readOnly = true)
    public kn.org.deliverybackend.dto.order.OrderDaySummaryDTO getPeriodSummary(String fromDate, String toDate) {
        LocalDate firstDay = parseDay(fromDate), lastDay = parseDay(toDate);
        long orders = 0, delivered = 0, cancelled = 0, returned = 0, active = 0;
        java.math.BigDecimal amount = java.math.BigDecimal.ZERO;
        String fromUtc = firstDay == null ? null : calendar.toUtcSql(firstDay);
        String toUtc = lastDay == null ? null : calendar.toUtcSql(lastDay.plusDays(1));
        for (Object[] row : orderRepository.sumByStatusBetween(fromUtc, toUtc)) {
            String status = (String) row[0];
            long count = ((Number) row[1]).longValue();
            orders += count;
            switch (status == null ? "" : status) {
                case "DELIVERED" -> delivered += count;
                case "CANCELLED" -> cancelled += count;
                case "RETURNED" -> returned += count;
                default -> active += count;
            }
            // A cancelled order brings in nothing.
            if (!"CANCELLED".equals(status)) amount = amount.add(new java.math.BigDecimal(row[2].toString()));
        }
        return new kn.org.deliverybackend.dto.order.OrderDaySummaryDTO(firstDay, lastDay, orders, delivered, cancelled, returned, active, amount);
    }

    /** "2026-09-12" (or a longer ISO date-time, of which the day is used); null when blank. */
    private static LocalDate parseDay(String value) {
        if (value == null || value.isBlank()) return null;
        String day = value.trim();
        try {
            return LocalDate.parse(day.length() > 10 ? day.substring(0, 10) : day);
        } catch (DateTimeParseException e) {
            throw new InvalidRequestException("Dates must look like 2026-09-12.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public OrderDTO getOrderByIdForAdmin(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .filter(o -> !Boolean.TRUE.equals(o.getDeleted()))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
        OrderDTO dto = toOrderDTOWithItems(order);
        // What the order page needs to edit an order and to warn when the total no longer matches a payment.
        dto.setSubtotalAmount(order.getSubtotalAmount());
        dto.setDiscountAmount(order.getDiscountAmount());
        dto.setShippingFee(order.getShippingFee());
        java.math.BigDecimal paid = paymentRepository.findByOrderId(order.getId()).stream()
                .filter(p -> p.getAmount() != null && p.getStatus() != null
                        && (p.getStatus().equalsIgnoreCase("Completed") || p.getStatus().equalsIgnoreCase("Success")
                                || p.getStatus().equalsIgnoreCase("Paid")))
                .map(kn.org.deliverybackend.entity.Payment::getAmount)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        dto.setPaidAmount(paid.signum() > 0 ? paid : null);
        return dto;
    }

    @Override
    @Transactional
    public OrderDTO updateOrderStatus(UUID orderId, OrderStatusUpdateRequestDTO request, String changedBy) {
        if (request == null || request.getStatus() == null) {
            throw new InvalidStockOperationException("status is required");
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        OrderStatus current = OrderStatus.parse(order.getOrderStatus())
                .map(OrderStatus::normalize)
                .orElse(OrderStatus.PLACED);
        OrderStatus target = OrderStatus.parse(request.getStatus())
                .orElseThrow(() -> new InvalidStockOperationException(
                        "Unknown order status: " + request.getStatus()));

        if (current == target) {
            // No-op transition — return current snapshot without history pollution.
            return toOrderDTOWithItems(order);
        }
        if (!current.canTransitionTo(target)) {
            throw new InvalidStockOperationException(
                    "Illegal transition: " + current + " → " + target +
                            " (allowed: " + current.nextStates() + ")");
        }

        return transition(order, current, target, request.getNote(), changedBy,
                request.getCourierName(), request.getTrackingNumber(), request.getTrackingUrl(), false);
    }

    @Override
    @Transactional
    public boolean applyFromInvoiceApp(UUID orderId, OrderStatus target, String note, String changedBy,
                                       String courierName, String trackingNumber, String trackingUrl,
                                       boolean quiet) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        OrderStatus current = OrderStatus.parse(order.getOrderStatus())
                .map(OrderStatus::normalize)
                .orElse(OrderStatus.PLACED);
        // Erezer Invoice may skip steps (Placed straight to Shipped) but never moves an order back here.
        if (current == target || !OrderStatus.canFollowAhead(current, target)) {
            return false;
        }
        transition(order, current, target, note, changedBy, courierName, trackingNumber, trackingUrl, quiet);
        return true;
    }

    /**
     * Moves the order and does everything that goes with it: shipping details,
     * cancel and delivered dates, stock back on cancel, the timeline row, and the
     * event behind the customer's email, SMS and app notification.
     */
    private OrderDTO transition(Order order, OrderStatus current, OrderStatus target, String note, String changedBy,
                                String courierName, String trackingNumber, String trackingUrl, boolean quiet) {
        UUID orderId = order.getId();
        order.setOrderStatus(target.name());

        // Shipping-specific fields when transitioning to SHIPPED
        if (target == OrderStatus.SHIPPED) {
            if (courierName != null && !courierName.isBlank()) {
                order.setCourierName(courierName.trim());
            }
            if (trackingNumber != null && !trackingNumber.isBlank()) {
                order.setTrackingNumber(trackingNumber.trim());
            }
            order.setTrackingUrl(trackingLink(trackingUrl));
        }
        if (target == OrderStatus.CANCELLED) {
            order.setCancellationReason(note);
            order.setCancelledAt(java.time.LocalDateTime.now());
        }
        if (target == OrderStatus.DELIVERED && order.getDeliveredAt() == null) {
            // Capture the delivery timestamp once so the return window has a
            // stable reference even if status moves further (e.g. RETURNED).
            order.setDeliveredAt(java.time.LocalDateTime.now());
        }

        Order saved = orderRepository.save(order);

        // An admin cancelling leaves the same hole in inventory as a customer
        // cancelling, so the same credit-back applies. The `current == target`
        // short-circuit above means this runs at most once per order.
        if (target == OrderStatus.CANCELLED) {
            stockRestorer.restoreForCancelledOrder(saved.getId());
        }

        statusHistoryRepository.save(OrderStatusHistory.builder()
                .orderId(orderId)
                .fromStatus(current.name())
                .toStatus(target.name())
                .note(note)
                .changedBy(changedBy != null ? changedBy : "admin")
                .build());

        // Snapshot customer email — prefer the snapshot on the order row, fall
        // back to the Users row for legacy data.
        String email = saved.getCustomerEmail();
        if (email == null && saved.getClientId() != null) {
            email = usersRepository.findById(saved.getClientId())
                    .map(Users::getEmail).orElse(null);
        }

        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                this, saved.getId(), email,
                current, target,
                note,
                saved.getCourierName(),
                saved.getTrackingNumber(),
                quiet));

        return toOrderDTOWithItems(saved);
    }

    /** The courier's tracking page as the customer's email links to it: https only, or none. */
    static String trackingLink(String value) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        if (!v.toLowerCase(java.util.Locale.ROOT).startsWith("http")) v = "https://" + v;
        try {
            java.net.URI uri = java.net.URI.create(v);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getHost().contains(".") && v.length() <= 500) {
                return v;
            }
        } catch (IllegalArgumentException ignored) {
            // falls through to the message below
        }
        throw new InvalidStockOperationException("The tracking link has to be a web address that starts with https://");
    }

    @Override
    @Deprecated
    public OrderDTO updateOrderStatus(UUID orderId, String status) {
        OrderStatusUpdateRequestDTO dto = new OrderStatusUpdateRequestDTO();
        dto.setStatus(status);
        return updateOrderStatus(orderId, dto, "admin:legacy");
    }

    @Override
    @Transactional(readOnly = true)
    public OrderSummaryDTO getSummary() {
        List<Order> all = orderRepository.findAllOrders();
        long total = all.size();
        long pending = all.stream().filter(o -> {
            OrderStatus s = OrderStatus.parse(o.getOrderStatus()).orElse(null);
            return s != null && (s.normalize() == OrderStatus.PLACED
                    || s == OrderStatus.ACCEPTED
                    || s == OrderStatus.CALL_CONFIRMED
                    || s == OrderStatus.IN_PRODUCTION // older orders, before the step was dropped
                    || s == OrderStatus.PROCESSING);
        }).count();
        long inTransit = all.stream().filter(o -> {
            OrderStatus s = OrderStatus.parse(o.getOrderStatus()).orElse(null);
            return s != null && (s == OrderStatus.SHIPPED || s == OrderStatus.OUT_FOR_DELIVERY);
        }).count();
        long completed = all.stream().filter(o -> {
            OrderStatus s = OrderStatus.parse(o.getOrderStatus()).orElse(null);
            return s == OrderStatus.DELIVERED;
        }).count();
        return new OrderSummaryDTO(total, pending, inTransit, completed);
    }

    /** Paid or not, and once paid bKash's transaction id and time; the paying wallet only for staff. */
    private static void addBkash(OrderDTO dto, java.util.List<kn.org.deliverybackend.entity.Payment> payments, boolean forStaff) {
        dto.setPaymentState(kn.org.deliverybackend.payment.bkash.BkashPaymentState.of(dto.getPaymentMethod(), payments));
        kn.org.deliverybackend.payment.bkash.BkashPaymentState.completed(payments).ifPresent(p -> {
            dto.setBkashTrxId(p.getProviderTrxId());
            if (forStaff) dto.setBkashPayerAccount(p.getPayerAccount());
            java.util.Date at = p.getUpdatedAt() != null ? p.getUpdatedAt() : p.getCreatedAt();
            if (at != null) dto.setBkashPaidAt(java.time.LocalDateTime.ofInstant(at.toInstant(), java.time.ZoneId.systemDefault()));
        });
    }

    private void addRefunded(OrderDTO dto, UUID orderId) {
        java.math.BigDecimal back = paymentRefundRepository.findByOrderIdOrderByCreatedAtAsc(orderId).stream()
                .filter(r -> kn.org.deliverybackend.entity.PaymentRefund.COMPLETED.equals(r.getStatus()))
                .map(kn.org.deliverybackend.entity.PaymentRefund::getAmount)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        if (back.signum() > 0) dto.setBkashRefunded(back);
    }

    private OrderDTO toOrderDTOWithItems(Order order) {
        OrderDTO dto = orderMapper.toDTO(order);
        if ("BKASH".equalsIgnoreCase(order.getPaymentMethod())) {
            // Staff see the wallet that paid; the customer's own page leaves it out.
            addBkash(dto, paymentRepository.findByOrderId(order.getId()), true);
            addRefunded(dto, order.getId());
        }
        dto.setOrderItems(
                orderItemRepository.findByOrderId(order.getId())
                        .stream()
                        .map(this::toEnrichedItemDTO)
                        .collect(Collectors.toList())
        );
        // Enrich with customer info. Prefer the values snapshotted on the ORDER
        // (e.g. a phone/address the customer edited at/after checkout) over the
        // profile, falling back to the profile when the order has none.
        if (order.getClientId() != null) {
            usersRepository.findById(order.getClientId()).ifPresent(user -> {
                String orderName = order.getCustomerName();
                dto.setCustomerName((orderName != null && !orderName.isBlank())
                        ? orderName : buildName(user));
                String orderPhone = order.getCustomerPhone();
                dto.setCustomerPhone((orderPhone != null && !orderPhone.isBlank())
                        ? orderPhone : user.getPhoneNumber());
            });
        }
        // Enrich with rider info
        if (order.getRiderId() != null) {
            userRiderRepository.findById(order.getRiderId()).ifPresent(rider -> {
                dto.setRiderName(rider.getName());
                dto.setRiderPhone(rider.getContactPhone() != null ? rider.getContactPhone() : rider.getContactNo());
                dto.setRiderImageUrl(rider.getImageUrl());
                dto.setRiderVehicleType(rider.getVehicleType());
                dto.setRiderPlateNumber(rider.getPlateNumber());
                dto.setRiderRating(rider.getRating());
            });
        }
        return dto;
    }

    private String buildName(Users user) {
        String first = user.getFirstName() != null ? user.getFirstName() : "";
        String last = user.getLastName() != null ? user.getLastName() : "";
        String full = (first + " " + last).trim();
        return full.isEmpty() ? user.getPhoneNumber() : full;
    }

    private OrderItemDTO toEnrichedItemDTO(OrderItem item) {
        OrderItemDTO dto = orderItemMapper.toDTO(item);
        if (item.getProductId() != null) {
            productRepository.findById(item.getProductId()).ifPresent(product -> {
                dto.setProductName(product.getName());
                String chosen = linePicture.ofChoice(item);
                dto.setImageUrl(chosen != null ? chosen : product.getImageUrl());
                // The code kept with the order; the product's own only for a line saved without one.
                if (dto.getProductCode() == null) dto.setProductCode(product.getProductCode());
            });
        }
        return dto;
    }
}
