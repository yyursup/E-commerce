package com.marketplace.ecommerce.statistics.service.impl;

import com.marketplace.ecommerce.auth.entity.User;
import com.marketplace.ecommerce.auth.repository.UserRepository;
import com.marketplace.ecommerce.common.exception.CustomException;
import com.marketplace.ecommerce.order.entity.Order;
import com.marketplace.ecommerce.order.entity.OrderItem;
import com.marketplace.ecommerce.order.repository.OrderItemsRepository;
import com.marketplace.ecommerce.order.repository.OrderRepository;
import com.marketplace.ecommerce.order.valueObjects.OrderStatus;
import com.marketplace.ecommerce.payment.repository.EscrowRepository;
import com.marketplace.ecommerce.payment.valueObjects.EscrowStatus;
import com.marketplace.ecommerce.platform.repository.CommissionRepository;
import com.marketplace.ecommerce.product.entity.Product;
import com.marketplace.ecommerce.product.entity.ProductImage;
import com.marketplace.ecommerce.product.repository.ProductRepository;
import com.marketplace.ecommerce.product.valueObjects.ConditionGrade;
import com.marketplace.ecommerce.product.valueObjects.WarrantyType;
import com.marketplace.ecommerce.shop.entity.Shop;
import com.marketplace.ecommerce.shop.repository.ShopRepository;
import com.marketplace.ecommerce.statistics.dto.response.*;
import com.marketplace.ecommerce.statistics.service.StatisticsAnalyticsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StatisticsAnalyticsServiceImpl implements StatisticsAnalyticsService {

    private final OrderRepository orderRepository;
    private final OrderItemsRepository orderItemsRepository;
    private final ProductRepository productRepository;
    private final EscrowRepository escrowRepository;
    private final CommissionRepository commissionRepository;
    private final ShopRepository shopRepository;
    private final UserRepository userRepository;
    private final com.marketplace.ecommerce.shop.repository.ShopEscrowFundRepository shopEscrowFundRepository;

    public record DateRange(String period, LocalDate startDate, LocalDate endDate) {
        public LocalDateTime startDateTime() {
            return startDate.atStartOfDay();
        }
        public LocalDateTime endDateTime() {
            return endDate.atTime(LocalTime.MAX);
        }
    }

    private DateRange resolveDateRange(String period, LocalDate reqStart, LocalDate reqEnd) {
        String p = (period != null && !period.isBlank()) ? period.trim().toLowerCase() : "14d";
        LocalDate today = LocalDate.now();

        LocalDate start;
        LocalDate end = today;

        switch (p) {
            case "7d":
                start = today.minusDays(6);
                break;
            case "30d":
                start = today.minusDays(29);
                break;
            case "90d":
                start = today.minusDays(89);
                break;
            case "this_month":
                start = today.withDayOfMonth(1);
                end = today;
                break;
            case "last_month":
                LocalDate prevMonth = today.minusMonths(1);
                start = prevMonth.withDayOfMonth(1);
                end = prevMonth.withDayOfMonth(prevMonth.lengthOfMonth());
                break;
            case "custom":
                if (reqStart != null && reqEnd != null) {
                    if (reqStart.isAfter(reqEnd)) {
                        start = reqEnd;
                        end = reqStart;
                    } else {
                        start = reqStart;
                        end = reqEnd;
                    }
                    if (ChronoUnit.DAYS.between(start, end) > 365) {
                        start = end.minusDays(365);
                    }
                } else if (reqStart != null) {
                    start = reqStart;
                    end = reqStart.plusDays(13);
                } else if (reqEnd != null) {
                    end = reqEnd;
                    start = reqEnd.minusDays(13);
                } else {
                    p = "14d";
                    start = today.minusDays(13);
                }
                break;
            case "14d":
            default:
                p = "14d";
                start = today.minusDays(13);
                break;
        }

        return new DateRange(p, start, end);
    }

    @Override
    public AdminDashboardAnalyticsResponse getAdminDashboardAnalytics() {
        return getAdminDashboardAnalytics("14d", null, null);
    }

    @Override
    public AdminDashboardAnalyticsResponse getAdminDashboardAnalytics(String period, LocalDate startDate, LocalDate endDate) {
        DateRange range = resolveDateRange(period, startDate, endDate);
        long daysCount = ChronoUnit.DAYS.between(range.startDate(), range.endDate()) + 1;
        LocalDate prevStartDate = range.startDate().minusDays(daysCount);
        LocalDate prevEndDate = range.startDate().minusDays(1);
        LocalDateTime prevStartDateTime = prevStartDate.atStartOfDay();
        LocalDateTime prevEndDateTime = prevEndDate.atTime(LocalTime.MAX);

        // 1. Financial KPIs (Tính theo kỳ được chọn)
        BigDecimal totalGmv = orderRepository.getPlatformGmvBetween(range.startDateTime(), range.endDateTime());
        BigDecimal prevGmv = orderRepository.getPlatformGmvBetween(prevStartDateTime, prevEndDateTime);
        BigDecimal allTimeGmv = orderRepository.getPlatformTotalGmv();

        Double gmvGrowthRate = null;
        if (prevGmv != null && prevGmv.compareTo(BigDecimal.ZERO) > 0) {
            double rate = ((totalGmv.doubleValue() - prevGmv.doubleValue()) / prevGmv.doubleValue()) * 100.0;
            gmvGrowthRate = Math.round(rate * 10.0) / 10.0;
        } else if (totalGmv == null || totalGmv.compareTo(BigDecimal.ZERO) == 0) {
            gmvGrowthRate = 0.0;
        }

        BigDecimal settledRevenue = orderRepository.getPlatformSettledRevenueBetween(range.startDateTime(), range.endDateTime());
        BigDecimal allTimeSettledRevenue = orderRepository.getPlatformSettledRevenue();

        // Quỹ ký quỹ Escrow: Thời gian thực (Snapshot)
        BigDecimal activeEscrowBalance = escrowRepository.sumAmountByStatus(EscrowStatus.HELD);

        // Hoa hồng sàn trong kỳ: Lấy thực tế từ bảng Commission hoặc tổng trên Order
        BigDecimal totalPlatformCommission = commissionRepository.getTotalCommissionBetween(range.startDateTime(), range.endDateTime());
        if (totalPlatformCommission == null || totalPlatformCommission.compareTo(BigDecimal.ZERO) == 0) {
            totalPlatformCommission = orderRepository.getTotalPlatformCommissionBetween(range.startDateTime(), range.endDateTime());
        }
        if (totalPlatformCommission == null) {
            totalPlatformCommission = BigDecimal.ZERO;
        }

        // 2. Operational & Risk Metrics (Tính theo kỳ)
        long totalOrders = orderRepository.countByCreatedAtBetween(range.startDateTime(), range.endDateTime());
        long completedOrders = orderRepository.countByStatusInAndCreatedAtBetween(
                List.of(OrderStatus.COMPLETED, OrderStatus.DELIVERED), range.startDateTime(), range.endDateTime());
        long cancelledOrders = orderRepository.countByStatusAndCreatedAtBetween(OrderStatus.CANCELLED, range.startDateTime(), range.endDateTime());
        long returnedOrders = orderRepository.countByStatusAndCreatedAtBetween(OrderStatus.REFUNDED, range.startDateTime(), range.endDateTime());
        long pendingDisputes = escrowRepository.countByStatus(EscrowStatus.DISPUTED); // Realtime

        double fulfillmentRate = calculateFulfillmentRate(completedOrders, totalOrders);
        double returnRate = calculateOperationalRate(returnedOrders, totalOrders);
        double disputeRate = calculateOperationalRate(pendingDisputes, totalOrders);

        // 3. User & Merchant Growth (Realtime Network Status)
        long totalBuyers = userRepository.count();
        long totalShops = shopRepository.count();
        long verifiedKycShops = shopRepository.findAll().stream()
                .filter(s -> s.getUser() != null
                        && s.getUser().getIdentityCardNumber() != null
                        && !s.getUser().getIdentityCardNumber().isBlank())
                .count();
        double kycVerificationRate = calculateSafeRate(verifiedKycShops, totalShops);

        // 4. Daily Timeline based on date range
        List<Object[]> rawDailyGmv = (range.endDate().isEqual(LocalDate.now()))
                ? orderRepository.getDailyPlatformGmvSince(range.startDateTime())
                : orderRepository.getDailyPlatformGmvBetween(range.startDateTime(), range.endDateTime());
        Map<String, DailyPlatformTimelineDTO> timelineMap = new LinkedHashMap<>();

        LocalDate curAdmin = range.startDate();
        while (!curAdmin.isAfter(range.endDate())) {
            String dateStr = curAdmin.format(DateTimeFormatter.ISO_LOCAL_DATE);
            timelineMap.put(dateStr, DailyPlatformTimelineDTO.builder()
                    .date(dateStr)
                    .gmv(BigDecimal.ZERO)
                    .commission(BigDecimal.ZERO)
                    .orderCount(0L)
                    .build());
            curAdmin = curAdmin.plusDays(1);
        }

        for (Object[] row : rawDailyGmv) {
            if (row[0] != null) {
                String dStr = row[0].toString();
                BigDecimal gmvVal = castBigDecimal(row[1]);
                Long oCount = castLong(row[2]);
                BigDecimal commVal = row.length > 3 ? castBigDecimal(row[3]) : BigDecimal.ZERO;

                if (timelineMap.containsKey(dStr)) {
                    timelineMap.put(dStr, DailyPlatformTimelineDTO.builder()
                            .date(dStr)
                            .gmv(gmvVal)
                            .commission(commVal)
                            .orderCount(oCount)
                            .build());
                }
            }
        }
        List<DailyPlatformTimelineDTO> dailyTimeline = new ArrayList<>(timelineMap.values());

        // 5. Tech Condition Breakdown (Seal vs Like New vs As-is)
        List<TechConditionBreakdownDTO> conditionBreakdown = buildTechConditionBreakdown(null);

        // 6. Top Shops (Trong kỳ hoặc All-time fallback)
        List<Object[]> rawTopShops = orderRepository.getShopRankingByRevenueBetween(range.startDateTime(), range.endDateTime());
        if (rawTopShops == null || rawTopShops.isEmpty()) {
            rawTopShops = orderRepository.getShopRankingByRevenue();
        }
        List<TopShopAnalyticsDTO> topShops = rawTopShops.stream()
                .limit(5)
                .map(row -> {
                    UUID sId = (UUID) row[0];
                    String sName = (String) row[1];
                    BigDecimal rev = castBigDecimal(row[2]);
                    Long oCnt = castLong(row[3]);
                    BigDecimal comm = row.length > 4 ? castBigDecimal(row[4]) : BigDecimal.ZERO;

                    long sTotal = orderRepository.countByShopId(sId);
                    long sCompleted = orderRepository.countByShopIdAndStatus(sId, OrderStatus.COMPLETED)
                            + orderRepository.countByShopIdAndStatus(sId, OrderStatus.DELIVERED);
                    double sFulfillmentRate = calculateFulfillmentRate(sCompleted, sTotal);

                    return TopShopAnalyticsDTO.builder()
                            .shopId(sId)
                            .shopName(sName)
                            .isKycVerified(true)
                            .totalRevenue(rev)
                            .orderCount(oCnt)
                            .commissionContributed(comm)
                            .fulfillmentRate(sFulfillmentRate)
                            .build();
                })
                .toList();

        // 7. Top Categories (Số liệu bán & doanh thu thực tế từ OrderItems)
        List<Object[]> rawCatList = productRepository.getTopCategoriesByProductCount(PageRequest.of(0, 5));
        long totalProductsInTopCats = rawCatList.stream().mapToLong(r -> castLong(r[2])).sum();

        List<Object[]> catSalesMetrics = orderItemsRepository.getCategorySalesMetrics();
        Map<UUID, Object[]> salesMapByCat = new HashMap<>();
        for (Object[] row : catSalesMetrics) {
            if (row[0] != null) {
                salesMapByCat.put((UUID) row[0], row);
            }
        }

        BigDecimal totalSalesRevenueAllCats = catSalesMetrics.stream()
                .map(r -> castBigDecimal(r[2]))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<TopCategoryAnalyticsDTO> topCategories = rawCatList.stream()
                .map(row -> {
                    UUID cId = (UUID) row[0];
                    String cName = (String) row[1];
                    Long pCount = castLong(row[2]);

                    Object[] salesRow = salesMapByCat.get(cId);
                    Long soldQty = salesRow != null ? castLong(salesRow[1]) : 0L;
                    BigDecimal catRev = salesRow != null ? castBigDecimal(salesRow[2]) : BigDecimal.ZERO;

                    double share = 0.0;
                    if (totalSalesRevenueAllCats.compareTo(BigDecimal.ZERO) > 0) {
                        double rawShare = (catRev.doubleValue() * 100.0) / totalSalesRevenueAllCats.doubleValue();
                        share = (catRev.compareTo(totalSalesRevenueAllCats) < 0 && rawShare >= 99.95)
                                ? 99.9 : Math.round(rawShare * 10.0) / 10.0;
                    } else if (totalProductsInTopCats > 0) {
                        share = Math.round((pCount * 100.0 / totalProductsInTopCats) * 10.0) / 10.0;
                    }

                    return TopCategoryAnalyticsDTO.builder()
                            .categoryId(cId)
                            .categoryName(cName)
                            .productCount(pCount)
                            .orderItemsSold(soldQty)
                            .totalRevenue(catRev)
                            .revenueShare(share)
                            .build();
                })
                .toList();

        return AdminDashboardAnalyticsResponse.builder()
                .totalGmv(totalGmv)
                .settledRevenue(settledRevenue)
                .activeEscrowBalance(activeEscrowBalance)
                .totalPlatformCommission(totalPlatformCommission)
                .gmvGrowthRate(gmvGrowthRate)
                .allTimeGmv(allTimeGmv)
                .allTimeSettledRevenue(allTimeSettledRevenue)
                .totalOrders(totalOrders)
                .completedOrders(completedOrders)
                .cancelledOrders(cancelledOrders)
                .returnedOrders(returnedOrders)
                .fulfillmentRate(fulfillmentRate)
                .returnRate(returnRate)
                .disputeRate(disputeRate)
                .pendingDisputesCount(pendingDisputes)
                .totalBuyers(totalBuyers)
                .totalShops(totalShops)
                .verifiedKycShops(verifiedKycShops)
                .kycVerificationRate(kycVerificationRate)
                .conditionBreakdown(conditionBreakdown)
                .dailyTimeline(dailyTimeline)
                .topShops(topShops)
                .topCategories(topCategories)
                .selectedPeriod(range.period())
                .startDate(range.startDate().toString())
                .endDate(range.endDate().toString())
                .build();
    }

    @Override
    public SellerDashboardAnalyticsResponse getSellerDashboardAnalytics(UUID sellerAccountId) {
        return getSellerDashboardAnalytics(sellerAccountId, "14d", null, null);
    }

    @Override
    public SellerDashboardAnalyticsResponse getSellerDashboardAnalytics(
            UUID sellerAccountId, String period, LocalDate startDate, LocalDate endDate
    ) {
        User user = userRepository.findByAccountId(sellerAccountId)
                .orElseThrow(() -> new CustomException("Không tìm thấy thông tin tài khoản người bán."));
        Shop shop = shopRepository.findByUserId(user.getId())
                .orElseThrow(() -> new CustomException("Không tìm thấy thông tin Shop của bạn."));
        return buildShopDashboardAnalytics(shop, user, period, startDate, endDate);
    }

    @Override
    public SellerDashboardAnalyticsResponse getAdminShopAnalytics(
            UUID shopId, String period, LocalDate startDate, LocalDate endDate
    ) {
        Shop shop = shopRepository.findById(shopId)
                .orElseThrow(() -> new CustomException("Không tìm thấy thông tin Gian hàng."));
        User user = shop.getUser();
        if (user == null) {
            throw new CustomException("Gian hàng chưa có thông tin chủ sở hữu.");
        }
        return buildShopDashboardAnalytics(shop, user, period, startDate, endDate);
    }

    private SellerDashboardAnalyticsResponse buildShopDashboardAnalytics(
            Shop shop, User user, String period, LocalDate startDate, LocalDate endDate
    ) {
        DateRange range = resolveDateRange(period, startDate, endDate);

        long daysCount = ChronoUnit.DAYS.between(range.startDate(), range.endDate()) + 1;
        LocalDate prevStartDate = range.startDate().minusDays(daysCount);
        LocalDate prevEndDate = range.startDate().minusDays(1);
        LocalDateTime prevStartDateTime = prevStartDate.atStartOfDay();
        LocalDateTime prevEndDateTime = prevEndDate.atTime(LocalTime.MAX);

        // 1. Financial Performance KPIs (Tính theo kỳ)
        List<OrderStatus> revenueStatuses = List.of(OrderStatus.DELIVERED, OrderStatus.COMPLETED);
        BigDecimal totalRevenue = orderRepository.getRevenueByShopBetween(shop.getId(), revenueStatuses, range.startDateTime(), range.endDateTime());
        BigDecimal prevRevenue = orderRepository.getRevenueByShopBetween(shop.getId(), revenueStatuses, prevStartDateTime, prevEndDateTime);
        BigDecimal allTimeRevenue = orderRepository.getRevenueByShop(shop.getId(), revenueStatuses);

        Double revenueGrowthRate = null;
        if (prevRevenue != null && prevRevenue.compareTo(BigDecimal.ZERO) > 0) {
            double rate = ((totalRevenue.doubleValue() - prevRevenue.doubleValue()) / prevRevenue.doubleValue()) * 100.0;
            revenueGrowthRate = Math.round(rate * 10.0) / 10.0;
        } else if (totalRevenue == null || totalRevenue.compareTo(BigDecimal.ZERO) == 0) {
            revenueGrowthRate = 0.0;
        }

        List<OrderStatus> estimatedStatuses = List.of(
                OrderStatus.CONFIRMED, OrderStatus.PROCESSING, OrderStatus.SHIPPING,
                OrderStatus.DELIVERED, OrderStatus.PENDING_PAYMENT, OrderStatus.PENDING);
        BigDecimal estimatedRevenue = orderRepository.getEstimatedRevenueByShopBetween(shop.getId(), estimatedStatuses, range.startDateTime(), range.endDateTime());

        // Lấy phí hoa hồng thực tế: theo user.getId() từ bảng Commission hoặc tổng trên Order
        BigDecimal totalCommissionPaid = commissionRepository.getTotalCommissionBySellerBetween(user.getId(), range.startDateTime(), range.endDateTime());
        if (totalCommissionPaid == null || totalCommissionPaid.compareTo(BigDecimal.ZERO) == 0) {
            totalCommissionPaid = orderRepository.getTotalPlatformCommissionByShopBetween(shop.getId(), range.startDateTime(), range.endDateTime());
        }
        if (totalCommissionPaid == null) {
            totalCommissionPaid = BigDecimal.ZERO;
        }
        BigDecimal settledNetIncome = totalRevenue.subtract(totalCommissionPaid);
        if (settledNetIncome.compareTo(BigDecimal.ZERO) < 0) {
            settledNetIncome = BigDecimal.ZERO;
        }

        // Quỹ ký quỹ Escrow đang chờ giải ngân: Realtime snapshot
        List<OrderStatus> pendingEscrowStatuses = List.of(
                OrderStatus.CONFIRMED, OrderStatus.PROCESSING, OrderStatus.SHIPPING, OrderStatus.DELIVERED);
        BigDecimal pendingEscrowRevenue = orderRepository.getPendingEscrowRevenueByShop(shop.getId(), pendingEscrowStatuses);
        if (pendingEscrowRevenue == null || pendingEscrowRevenue.compareTo(BigDecimal.ZERO) < 0) {
            pendingEscrowRevenue = BigDecimal.ZERO;
        }

        // 2. Fulfillment Metrics (Tính theo kỳ)
        long totalOrders = orderRepository.countByShopIdAndCreatedAtBetween(shop.getId(), range.startDateTime(), range.endDateTime());
        long completedOrders = orderRepository.countByShopIdAndStatusInAndCreatedAtBetween(
                shop.getId(), List.of(OrderStatus.COMPLETED, OrderStatus.DELIVERED), range.startDateTime(), range.endDateTime());
        long returnedOrders = orderRepository.countByShopIdAndStatusAndCreatedAtBetween(shop.getId(), OrderStatus.REFUNDED, range.startDateTime(), range.endDateTime());
        long cancelledOrders = orderRepository.countByShopIdAndStatusAndCreatedAtBetween(shop.getId(), OrderStatus.CANCELLED, range.startDateTime(), range.endDateTime());

        double fulfillmentRate = calculateFulfillmentRate(completedOrders, totalOrders);
        double returnRate = calculateOperationalRate(returnedOrders, totalOrders);

        BigDecimal aov = completedOrders > 0
                ? totalRevenue.divide(BigDecimal.valueOf(completedOrders), 0, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        Map<String, Long> orderCountByStatus = new LinkedHashMap<>();
        for (OrderStatus st : OrderStatus.values()) {
            orderCountByStatus.put(st.name(), orderRepository.countByShopIdAndStatusAndCreatedAtBetween(shop.getId(), st, range.startDateTime(), range.endDateTime()));
        }

        // 3. Daily Sales Timeline based on date range
        List<Object[]> rawShopSales = (range.endDate().isEqual(LocalDate.now()))
                ? orderRepository.getShopDailySalesSince(shop.getId(), range.startDateTime())
                : orderRepository.getShopDailySalesBetween(shop.getId(), range.startDateTime(), range.endDateTime());
        Map<String, DailySalesPointDTO> salesMap = new LinkedHashMap<>();

        LocalDate curSeller = range.startDate();
        while (!curSeller.isAfter(range.endDate())) {
            String dStr = curSeller.format(DateTimeFormatter.ISO_LOCAL_DATE);
            salesMap.put(dStr, DailySalesPointDTO.builder()
                    .date(dStr)
                    .revenue(BigDecimal.ZERO)
                    .orderCount(0L)
                    .build());
            curSeller = curSeller.plusDays(1);
        }

        for (Object[] row : rawShopSales) {
            if (row[0] != null) {
                String dStr = row[0].toString();
                BigDecimal rev = castBigDecimal(row[1]);
                Long cnt = castLong(row[2]);
                if (salesMap.containsKey(dStr)) {
                    salesMap.put(dStr, DailySalesPointDTO.builder()
                            .date(dStr)
                            .revenue(rev)
                            .orderCount(cnt)
                            .build());
                }
            }
        }
        List<DailySalesPointDTO> salesTimeline = new ArrayList<>(salesMap.values());

        // 4. Top Best Selling Tech Products
        List<Object[]> topProductRows = orderItemsRepository.getTopSellingProductsByShop(shop.getId(), PageRequest.of(0, 5));
        List<TopProductSalesDTO> topProducts = topProductRows.stream()
                .map(row -> {
                    UUID pId = (UUID) row[0];
                    String pName = (String) row[1];
                    ConditionGrade cGrade = (ConditionGrade) row[2];
                    BigDecimal uPrice = castBigDecimal(row[3]);
                    Long soldQty = castLong(row[4]);
                    BigDecimal pRevenue = castBigDecimal(row[5]);
                    Integer remStock = castInteger(row[6]);

                    Product p = productRepository.findById(pId).orElse(null);
                    String imgUrl = null;
                    if (p != null && p.getImages() != null && !p.getImages().isEmpty()) {
                        imgUrl = p.getImages().stream().map(ProductImage::getImageUrl).findFirst().orElse(null);
                    }

                    return TopProductSalesDTO.builder()
                            .productId(pId)
                            .productName(pName)
                            .conditionGrade(cGrade != null ? cGrade.name() : ConditionGrade.GRADE_LIKE_NEW.name())
                            .conditionGradeLabel(cGrade != null ? cGrade.getDescription() : "Like New 99%")
                            .price(uPrice)
                            .soldQuantity(soldQty)
                            .revenue(pRevenue)
                            .remainingStock(remStock != null ? remStock : 0)
                            .imageUrl(imgUrl)
                            .build();
                })
                .toList();

        // 5. Condition Breakdown of the shop
        List<TechConditionBreakdownDTO> conditionSalesBreakdown = buildTechConditionBreakdown(shop.getId());

        // 6. Low stock alerts (< 3 items)
        List<Product> lowStockEntities = productRepository.findLowStockProductsByShop(shop.getId(), 3, PageRequest.of(0, 5));
        List<LowStockAlertDTO> lowStockAlerts = lowStockEntities.stream()
                .map(p -> LowStockAlertDTO.builder()
                        .productId(p.getId())
                        .productName(p.getName())
                        .sku(p.getSku())
                        .conditionGrade(p.getConditionGrade() != null ? p.getConditionGrade().name() : null)
                        .conditionGradeLabel(p.getConditionGrade() != null ? p.getConditionGrade().getDescription() : null)
                        .remainingStock(p.getQuantity())
                        .basePrice(p.getBasePrice())
                        .imageUrl(p.getImages() != null && !p.getImages().isEmpty()
                                ? p.getImages().stream().map(ProductImage::getImageUrl).findFirst().orElse(null)
                                : null)
                        .build())
                .toList();

        boolean isKycVerified = user.getIdentityCardNumber() != null && !user.getIdentityCardNumber().isBlank();

        return SellerDashboardAnalyticsResponse.builder()
                .shopName(shop.getName())
                .isKycVerified(isKycVerified)
                .settledNetIncome(settledNetIncome)
                .pendingEscrowRevenue(pendingEscrowRevenue)
                .totalRevenue(totalRevenue)
                .estimatedRevenue(estimatedRevenue)
                .totalCommissionPaid(totalCommissionPaid != null ? totalCommissionPaid : BigDecimal.ZERO)
                .averageOrderValue(aov)
                .revenueGrowthRate(revenueGrowthRate)
                .allTimeRevenue(allTimeRevenue)
                .totalOrders(totalOrders)
                .completedOrders(completedOrders)
                .returnedOrders(returnedOrders)
                .cancelledOrders(cancelledOrders)
                .fulfillmentRate(fulfillmentRate)
                .returnRate(returnRate)
                .orderCountByStatus(orderCountByStatus)
                .salesTimeline(salesTimeline)
                .topProducts(topProducts)
                .conditionSalesBreakdown(conditionSalesBreakdown)
                .lowStockAlerts(lowStockAlerts)
                .selectedPeriod(range.period())
                .startDate(range.startDate().toString())
                .endDate(range.endDate().toString())
                .build();
    }

    @Override
    public List<AdminShopPerformanceDTO> getAdminShopsPerformance(
            String period, LocalDate startDate, LocalDate endDate, String search
    ) {
        DateRange range = resolveDateRange(period, startDate, endDate);

        List<Shop> allShops = shopRepository.findAll();
        if (search != null && !search.trim().isEmpty()) {
            String q = search.trim().toLowerCase();
            allShops = allShops.stream().filter(s -> {
                boolean matchShop = s.getName() != null && s.getName().toLowerCase().contains(q);
                boolean matchPhone = s.getPhoneNumber() != null && s.getPhoneNumber().contains(q);
                boolean matchUser = false;
                if (s.getUser() != null) {
                    User u = s.getUser();
                    matchUser = (u.getFullName() != null && u.getFullName().toLowerCase().contains(q))
                            || (u.getEmail() != null && u.getEmail().toLowerCase().contains(q))
                            || (u.getPhoneNumber() != null && u.getPhoneNumber().contains(q));
                }
                return matchShop || matchPhone || matchUser;
            }).toList();
        }

        // 1. Revenue & Completed order counts by shop
        List<Object[]> rawShopRevenue = orderRepository.getShopRankingByRevenueBetween(range.startDateTime(), range.endDateTime());
        Map<UUID, Object[]> revenueMap = new HashMap<>();
        for (Object[] r : rawShopRevenue) {
            if (r[0] != null) {
                revenueMap.put((UUID) r[0], r);
            }
        }

        // 1b. Doanh thu tiền hàng theo shop (subtotal - voucher shop, không gồm cước ship) - cùng cơ sở với dashboard Seller
        List<Object[]> rawMerchandise = orderRepository.getShopMerchandiseRevenueBetween(range.startDateTime(), range.endDateTime());
        Map<UUID, BigDecimal> merchandiseRevenueMap = new HashMap<>();
        for (Object[] r : rawMerchandise) {
            if (r[0] != null) {
                merchandiseRevenueMap.put((UUID) r[0], castBigDecimal(r[1]));
            }
        }

        // 1c. Hoa hồng đã ghi nhận trong kỳ theo chủ shop (bảng Commission) - cùng nguồn với dashboard Seller
        List<Object[]> rawCommissions = commissionRepository.getCommissionBySellerBetween(range.startDateTime(), range.endDateTime());
        Map<UUID, BigDecimal> commissionBySellerMap = new HashMap<>();
        for (Object[] r : rawCommissions) {
            if (r[0] != null) {
                commissionBySellerMap.put((UUID) r[0], castBigDecimal(r[1]));
            }
        }

        // 2. Total orders by shop in period
        List<Object[]> rawTotalOrders = orderRepository.getShopTotalOrderCountsBetween(range.startDateTime(), range.endDateTime());
        Map<UUID, Long> totalOrdersMap = new HashMap<>();
        for (Object[] r : rawTotalOrders) {
            if (r[0] != null) {
                totalOrdersMap.put((UUID) r[0], castLong(r[1]));
            }
        }

        // 3. Returned orders by shop in period
        List<Object[]> rawReturnedOrders = orderRepository.getShopStatusOrderCountsBetween(range.startDateTime(), range.endDateTime(), OrderStatus.REFUNDED);
        Map<UUID, Long> returnedOrdersMap = new HashMap<>();
        for (Object[] r : rawReturnedOrders) {
            if (r[0] != null) {
                returnedOrdersMap.put((UUID) r[0], castLong(r[1]));
            }
        }

        // 4. Cancelled orders by shop in period
        List<Object[]> rawCancelledOrders = orderRepository.getShopStatusOrderCountsBetween(range.startDateTime(), range.endDateTime(), OrderStatus.CANCELLED);
        Map<UUID, Long> cancelledOrdersMap = new HashMap<>();
        for (Object[] r : rawCancelledOrders) {
            if (r[0] != null) {
                cancelledOrdersMap.put((UUID) r[0], castLong(r[1]));
            }
        }

        // 5. Pending escrow revenue by shop
        List<OrderStatus> pendingEscrowStatuses = List.of(
                OrderStatus.CONFIRMED, OrderStatus.PROCESSING, OrderStatus.SHIPPING, OrderStatus.DELIVERED);
        List<Object[]> rawPendingEscrows = orderRepository.getAllShopsPendingEscrowRevenue(pendingEscrowStatuses);
        Map<UUID, BigDecimal> pendingEscrowMap = new HashMap<>();
        for (Object[] r : rawPendingEscrows) {
            if (r[0] != null) {
                pendingEscrowMap.put((UUID) r[0], castBigDecimal(r[1]));
            }
        }

        // 6. Escrow funds map
        List<com.marketplace.ecommerce.shop.entity.ShopEscrowFund> funds = shopEscrowFundRepository.findAll();
        Map<UUID, com.marketplace.ecommerce.shop.entity.ShopEscrowFund> fundMap = new HashMap<>();
        for (var f : funds) {
            if (f.getShop() != null) {
                fundMap.put(f.getShop().getId(), f);
            }
        }

        List<AdminShopPerformanceDTO> result = new ArrayList<>();
        for (Shop s : allShops) {
            UUID sId = s.getId();
            User u = s.getUser();

            Object[] revRow = revenueMap.get(sId);
            BigDecimal gmv = revRow != null ? castBigDecimal(revRow[2]) : BigDecimal.ZERO;
            Long completed = revRow != null ? castLong(revRow[3]) : 0L;

            // Hoa hồng thực tế của kỳ: ưu tiên bảng Commission theo chủ shop; nếu chưa có thì cộng platformCommission
            // của các đơn đã giao/hoàn tất (giống logic dashboard Seller, không dùng tỷ lệ cố định).
            BigDecimal commission = u != null ? commissionBySellerMap.get(u.getId()) : null;
            if (commission == null || commission.compareTo(BigDecimal.ZERO) == 0) {
                commission = revRow != null && revRow.length > 4 ? castBigDecimal(revRow[4]) : BigDecimal.ZERO;
            }
            // Thực nhận = tiền hàng (đã trừ voucher shop, không gồm cước ship) - hoa hồng, đúng với "Thu nhập thực nhận" của Seller
            BigDecimal merchandiseRevenue = merchandiseRevenueMap.getOrDefault(sId, BigDecimal.ZERO);
            BigDecimal netIncome = merchandiseRevenue.subtract(commission);
            if (netIncome.compareTo(BigDecimal.ZERO) < 0) {
                netIncome = BigDecimal.ZERO;
            }

            Long totalOrders = totalOrdersMap.getOrDefault(sId, 0L);
            Long returned = returnedOrdersMap.getOrDefault(sId, 0L);
            Long cancelled = cancelledOrdersMap.getOrDefault(sId, 0L);
            Double returnRate = totalOrders > 0 ? (Math.round((returned * 100.0 / totalOrders) * 10.0) / 10.0) : 0.0;

            BigDecimal pendingEscrow = pendingEscrowMap.getOrDefault(sId, BigDecimal.ZERO);

            var fund = fundMap.get(sId);
            boolean isKycVerified = u != null && u.getIdentityCardNumber() != null && !u.getIdentityCardNumber().isBlank();

            result.add(AdminShopPerformanceDTO.builder()
                    .shopId(sId)
                    .shopName(s.getName())
                    .logoUrl(s.getLogoUrl())
                    .ownerName(u != null ? u.getFullName() : null)
                    .ownerEmail(u != null ? u.getEmail() : null)
                    .ownerPhone(u != null ? (u.getPhoneNumber() != null ? u.getPhoneNumber() : s.getPhoneNumber()) : s.getPhoneNumber())
                    .trustLevel(s.getTrustLevel() != null ? s.getTrustLevel() : 1)
                    .isKycVerified(isKycVerified)
                    .shopStatus(s.getStatus())
                    .createdAt(s.getCreatedAt())
                    .totalGmv(gmv)
                    .settledNetIncome(netIncome)
                    .platformCommission(commission)
                    .completedOrders(completed)
                    .totalOrders(totalOrders)
                    .returnedOrders(returned)
                    .cancelledOrders(cancelled)
                    .returnRate(returnRate)
                    .fundId(fund != null ? fund.getId() : null)
                    .escrowFundBalance(fund != null ? fund.getBalance() : BigDecimal.ZERO)
                    .requiredEscrowDeposit(fund != null ? fund.getCommittedAmount() : BigDecimal.ZERO)
                    .isDeficit(fund != null && Boolean.TRUE.equals(fund.getIsDeficit()))
                    .deficitAmount(fund != null ? fund.getDeficitAmount() : BigDecimal.ZERO)
                    .deficitDeadline(fund != null ? fund.getDeficitDeadline() : null)
                    .fundStatus(fund != null ? fund.getStatus() : null)
                    .pendingEscrowRevenue(pendingEscrow)
                    .build());
        }

        result.sort((a, b) -> {
            int cmp = b.getTotalGmv().compareTo(a.getTotalGmv());
            if (cmp != 0) return cmp;
            return Long.compare(b.getTotalOrders(), a.getTotalOrders());
        });

        return result;
    }

    @Override
    public BuyerSpendingAnalyticsResponse getBuyerSpendingAnalytics(UUID buyerAccountId) {
        User user = userRepository.findByAccountId(buyerAccountId)
                .orElseThrow(() -> new CustomException("Không tìm thấy thông tin tài khoản người mua."));

        // 1. Personal Spending Overview
        BigDecimal totalSpent = orderRepository.getBuyerTotalSpent(user.getId());
        List<Order> userOrders = orderRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
        long totalOrders = userOrders.size();
        long completedOrders = userOrders.stream()
                .filter(o -> o.getStatus() == OrderStatus.COMPLETED || o.getStatus() == OrderStatus.DELIVERED)
                .count();
        long deliveringOrders = userOrders.stream()
                .filter(o -> o.getStatus() == OrderStatus.SHIPPING || o.getStatus() == OrderStatus.PROCESSING)
                .count();

        BigDecimal totalVoucherSaved = orderRepository.getBuyerTotalVoucherSaved(user.getId());

        // 2. Spending by Category
        List<Object[]> rawCatSpend = orderItemsRepository.getBuyerCategorySpending(user.getId());
        BigDecimal sumCatSpend = rawCatSpend.stream()
                .map(r -> castBigDecimal(r[2]))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<CategorySpendingDTO> categorySpending = rawCatSpend.stream()
                .map(row -> {
                    UUID catId = (UUID) row[0];
                    String catName = (String) row[1];
                    BigDecimal amount = castBigDecimal(row[2]);
                    Long qty = castLong(row[3]);
                    double pct = sumCatSpend.compareTo(BigDecimal.ZERO) > 0
                            ? Math.round(amount.doubleValue() * 1000.0 / sumCatSpend.doubleValue()) / 10.0
                            : 0.0;

                    return CategorySpendingDTO.builder()
                            .categoryId(catId)
                            .categoryName(catName)
                            .amountSpent(amount)
                            .itemCount(qty)
                            .percentage(pct)
                            .build();
                })
                .toList();

        // 3. Purchased Tech Devices & Warranty Tracker
        List<OrderItem> purchasedOrderItems = orderItemsRepository.findPurchasedDevicesByUser(user.getId(), PageRequest.of(0, 10));
        BigDecimal techSavingsAccumulator = totalVoucherSaved != null ? totalVoucherSaved : BigDecimal.ZERO;

        List<PurchasedDeviceDTO> purchasedDevices = new ArrayList<>();
        for (OrderItem item : purchasedOrderItems) {
            Product p = item.getProduct();
            ConditionGrade grade = p != null ? p.getConditionGrade() : ConditionGrade.GRADE_LIKE_NEW;
            WarrantyType wType = p != null ? p.getWarrantyType() : WarrantyType.SHOP;

            // Tính ước tính số tiền tiết kiệm được khi mua đồ cũ/lướt thay vì mua mới 100% nguyên seal
            if (grade == ConditionGrade.GRADE_LIKE_NEW || grade == ConditionGrade.GRADE_OPEN_BOX) {
                techSavingsAccumulator = techSavingsAccumulator.add(item.getTotalPrice().multiply(BigDecimal.valueOf(0.25)));
            } else if (grade == ConditionGrade.GRADE_FAIR || grade == ConditionGrade.GRADE_AS_IS) {
                techSavingsAccumulator = techSavingsAccumulator.add(item.getTotalPrice().multiply(BigDecimal.valueOf(0.40)));
            }

            String wStatus = "ACTIVE";
            if (wType == WarrantyType.NONE) {
                wStatus = "NOT_APPLICABLE";
            } else if (item.getCreatedAt() != null && item.getCreatedAt().isBefore(LocalDateTime.now().minusMonths(6))) {
                wStatus = "EXPIRED";
            }

            String img = null;
            if (p != null && p.getImages() != null && !p.getImages().isEmpty()) {
                img = p.getImages().stream().map(ProductImage::getImageUrl).findFirst().orElse(null);
            }

            purchasedDevices.add(PurchasedDeviceDTO.builder()
                    .orderId(item.getOrder().getId())
                    .orderNumber(item.getOrder().getOrderNumber())
                    .productId(p != null ? p.getId() : null)
                    .productName(item.getProductName())
                    .conditionGrade(grade != null ? grade.name() : null)
                    .conditionGradeLabel(grade != null ? grade.getDescription() : "Hàng Like New")
                    .warrantyType(wType != null ? wType.name() : null)
                    .warrantyTypeLabel(wType != null ? wType.getDescription() : "Bảo hành tiêu chuẩn")
                    .purchasePrice(item.getUnitPrice())
                    .purchaseDate(item.getCreatedAt())
                    .warrantyStatus(wStatus)
                    .imageUrl(img)
                    .build());
        }

        return BuyerSpendingAnalyticsResponse.builder()
                .totalSpent(totalSpent != null ? totalSpent : BigDecimal.ZERO)
                .totalOrders(totalOrders)
                .completedOrders(completedOrders)
                .deliveringOrders(deliveringOrders)
                .totalVoucherSaved(totalVoucherSaved != null ? totalVoucherSaved : BigDecimal.ZERO)
                .estimatedTechSavings(techSavingsAccumulator.setScale(0, RoundingMode.HALF_UP))
                .categorySpending(categorySpending)
                .purchasedDevices(purchasedDevices)
                .build();
    }

    private List<TechConditionBreakdownDTO> buildTechConditionBreakdown(UUID shopId) {
        List<Object[]> rawList = orderItemsRepository.getConditionGradeBreakdown(shopId);
        BigDecimal totalRevenue = rawList.stream()
                .map(r -> castBigDecimal(r[3]))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<TechConditionBreakdownDTO> result = new ArrayList<>();
        for (ConditionGrade grade : ConditionGrade.values()) {
            Object[] match = rawList.stream()
                    .filter(r -> r[0] == grade)
                    .findFirst()
                    .orElse(null);

            Long pCount = match != null ? castLong(match[1]) : 0L;
            Long soldQty = match != null ? castLong(match[2]) : 0L;
            BigDecimal rev = match != null ? castBigDecimal(match[3]) : BigDecimal.ZERO;
            double pct = 0.0;
            if (totalRevenue.compareTo(BigDecimal.ZERO) > 0) {
                double rawPct = (rev.doubleValue() * 100.0) / totalRevenue.doubleValue();
                pct = (rev.compareTo(totalRevenue) < 0 && rawPct >= 99.95)
                        ? 99.9 : Math.round(rawPct * 10.0) / 10.0;
            }

            result.add(TechConditionBreakdownDTO.builder()
                    .conditionGrade(grade.name())
                    .label(grade.getDescription())
                    .productCount(pCount)
                    .soldQuantity(soldQty)
                    .totalRevenue(rev)
                    .percentage(pct)
                    .build());
        }
        return result;
    }

    private double calculateFulfillmentRate(long completed, long total) {
        if (total <= 0 || completed <= 0) return 0.0;
        if (completed >= total) return 100.0;
        double raw = (completed * 100.0) / total;
        double rounded = Math.round(raw * 10.0) / 10.0;
        if (rounded >= 100.0 && completed < total) {
            return 99.9;
        }
        return rounded;
    }

    private double calculateOperationalRate(long count, long total) {
        if (total <= 0 || count <= 0) return 0.0;
        double raw = (count * 100.0) / total;
        if (raw < 0.1) {
            return Math.round(raw * 100.0) / 100.0;
        }
        return Math.round(raw * 10.0) / 10.0;
    }

    private double calculateSafeRate(long count, long total) {
        if (total <= 0 || count <= 0) return 0.0;
        if (count >= total) return 100.0;
        double raw = (count * 100.0) / total;
        double rounded = Math.round(raw * 10.0) / 10.0;
        if (rounded >= 100.0 && count < total) {
            return 99.9;
        }
        return rounded;
    }

    private BigDecimal castBigDecimal(Object val) {
        if (val == null) return BigDecimal.ZERO;
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(val.toString());
    }

    private Long castLong(Object val) {
        if (val == null) return 0L;
        if (val instanceof Long l) return l;
        if (val instanceof Number n) return n.longValue();
        return Long.parseLong(val.toString());
    }

    private Integer castInteger(Object val) {
        if (val == null) return 0;
        if (val instanceof Integer i) return i;
        if (val instanceof Number n) return n.intValue();
        return Integer.parseInt(val.toString());
    }
}
