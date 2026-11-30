package com.marketplace.ecommerce.order.repository;

import com.marketplace.ecommerce.order.entity.Order;
import com.marketplace.ecommerce.order.valueObjects.OrderStatus;
import com.marketplace.ecommerce.shop.entity.Shop;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<Order, UUID>, JpaSpecificationExecutor<Order> {
  @Query("SELECT new com.marketplace.ecommerce.order.dto.response.OrderStatusSummary(o.status, COUNT(o), SUM(o.total)) FROM Order o WHERE o.user.id = :userId GROUP BY o.status")
  List<com.marketplace.ecommerce.order.dto.response.OrderStatusSummary> summarizeByUserId(@Param("userId") UUID userId);

  @Query("SELECT new com.marketplace.ecommerce.order.dto.response.OrderStatusSummary(o.status, COUNT(o), SUM(o.total)) FROM Order o WHERE o.shop.id = :shopId GROUP BY o.status")
  List<com.marketplace.ecommerce.order.dto.response.OrderStatusSummary> summarizeByShopId(@Param("shopId") UUID shopId);

  Optional<Order> findByOrderNumber(String orderNumber);

  // Phí vận chuyển các đơn đã tạo vận đơn GHN (màn hình admin "Phí vận chuyển")
  org.springframework.data.domain.Page<Order> findByGhnOrderCodeIsNotNull(org.springframework.data.domain.Pageable pageable);

  long countByGhnOrderCodeIsNotNull();

  @Query("SELECT COALESCE(SUM(o.shippingFee), 0) FROM Order o WHERE o.ghnOrderCode IS NOT NULL")
  BigDecimal sumShippingFeeOfGhnOrders();

  List<Order> findByUserIdOrderByCreatedAtDesc(UUID userId);

  List<Order> findByUserIdAndStatusOrderByCreatedAtDesc(UUID userId, OrderStatus status);

  @Query("""
          SELECT COUNT(o)
          FROM Order o
          WHERE o.user.id = :userId
            AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED
                 OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED)
      """)
  long countCompletedOrdersByUserId(@Param("userId") UUID userId);

  List<Order> findByShopIdOrderByCreatedAtDesc(UUID shopId);

  List<Order> findByShopIdAndStatusOrderByCreatedAtDesc(UUID shopId, OrderStatus status);

  List<Order> findAllByOrderByCreatedAtDesc();

  List<Order> findByStatusOrderByCreatedAtDesc(OrderStatus status);

  Optional<Order> findByGhnOrderCode(String ghnOrderCode);

  @Query("""
          select o.id
          from Order o
          where o.status = :status
            and o.receivedByBuyer = false
            and o.deliveredAt < :threshold
          order by o.deliveredAt asc
      """)
  List<UUID> findIdsByStatusAndReceivedByBuyerFalseAndDeliveredAtBefore(
      @Param("status") OrderStatus status,
      @Param("threshold") LocalDateTime threshold);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select o from Order o where o.id = :id")
  Optional<Order> findByIdForUpdate(@Param("id") UUID id);

  /**
   * Doanh thu ước tính: tổng tiền hàng (subtotal), không bao gồm phí ship (bên
   * thứ 3).
   */
  @Query("""
      SELECT COALESCE(SUM(o.subtotal), 0)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.status IN :statuses
      """)
  BigDecimal getEstimatedRevenueByShop(
      @Param("shopId") UUID shopId,
      @Param("statuses") List<OrderStatus> statuses);

  /**
   * Doanh thu thực nhận đang chờ giải ngân trong Ký quỹ (Escrow):
   * Chỉ tính các đơn hàng đã thanh toán thành công và tiền đang được bảo đảm trong Escrow
   * (CONFIRMED, PROCESSING, SHIPPING, DELIVERED).
   * Số tiền thực nhận = subtotal - shopDiscountAmount - platformCommission (voucher Sàn do Sàn tài trợ không trừ).
   */
  @Query("""
      SELECT COALESCE(SUM(
          CASE
              WHEN (o.subtotal - COALESCE(o.shopDiscountAmount, 0) - COALESCE(o.platformCommission, 0)) > 0 
              THEN (o.subtotal - COALESCE(o.shopDiscountAmount, 0) - COALESCE(o.platformCommission, 0))
              ELSE 0 
          END
      ), 0)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.status IN :statuses
      """)
  BigDecimal getPendingEscrowRevenueByShop(
      @Param("shopId") UUID shopId,
      @Param("statuses") List<OrderStatus> statuses);

  /**
   * Doanh thu từ đơn đã giao/hoàn thành: tổng tiền hàng sau khi trừ voucher shop (subtotal - shopDiscount), không bao gồm
   * phí ship.
   */
  @Query("""
      SELECT COALESCE(SUM(o.subtotal - COALESCE(o.shopDiscountAmount, 0)), 0)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.status IN :revenueStatuses
      """)
  BigDecimal getRevenueByShop(
      @Param("shopId") UUID shopId,
      @Param("revenueStatuses") List<OrderStatus> revenueStatuses);

  long countByShop_IdAndCreatedAtAfter(UUID shopId, LocalDateTime createdAt);

  @Query("""
      SELECT o.shop.id, o.shop.name, COALESCE(SUM(o.total), 0), COUNT(o), COALESCE(SUM(o.platformCommission), 0)
      FROM Order o
      WHERE o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
      OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED
      GROUP BY o.shop.id, o.shop.name
      ORDER BY SUM(o.total) DESC
      """)
  List<Object[]> getShopRankingByRevenue();

  long countByStatus(OrderStatus status);

  long countByShopIdAndStatus(UUID shopId, OrderStatus status);

  long countByShopId(UUID shopId);

  @Query("SELECT COALESCE(SUM(o.total), 0) FROM Order o WHERE o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED")
  BigDecimal getPlatformTotalGmv();

  @Query("""
      SELECT COALESCE(SUM(o.total), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED
  """)
  BigDecimal getPlatformGmvBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT COALESCE(SUM(o.total), 0)
      FROM Order o
      WHERE o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
         OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED
  """)
  BigDecimal getPlatformSettledRevenue();

  @Query("""
      SELECT COALESCE(SUM(o.total), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
          OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED)
  """)
  BigDecimal getPlatformSettledRevenueBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT o.shop.id, o.shop.name, COALESCE(SUM(o.total), 0), COUNT(o), COALESCE(SUM(o.platformCommission), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
          OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED)
      GROUP BY o.shop.id, o.shop.name
      ORDER BY SUM(o.total) DESC
  """)
  List<Object[]> getShopRankingByRevenueBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  /**
   * Doanh thu tiền hàng theo từng shop trong kỳ (đơn DELIVERED/COMPLETED): subtotal - voucher shop, không gồm cước ship.
   * Cùng cơ sở tính với "Thu nhập thực nhận" trên dashboard của Seller (getRevenueByShopBetween).
   */
  @Query("""
      SELECT o.shop.id, COALESCE(SUM(o.subtotal - COALESCE(o.shopDiscountAmount, 0)), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
          OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED)
      GROUP BY o.shop.id
  """)
  List<Object[]> getShopMerchandiseRevenueBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT o.shop.id, COUNT(o)
      FROM Order o
      WHERE o.createdAt >= :startDate AND o.createdAt <= :endDate
      GROUP BY o.shop.id
  """)
  List<Object[]> getShopTotalOrderCountsBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT o.shop.id, COUNT(o)
      FROM Order o
      WHERE o.createdAt >= :startDate AND o.createdAt <= :endDate
        AND o.status = :status
      GROUP BY o.shop.id
  """)
  List<Object[]> getShopStatusOrderCountsBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate,
      @Param("status") OrderStatus status
  );

  @Query("""
      SELECT o.shop.id, COALESCE(SUM(o.subtotal - COALESCE(o.shopDiscountAmount, 0)), 0)
      FROM Order o
      WHERE o.status IN :statuses
      GROUP BY o.shop.id
  """)
  List<Object[]> getAllShopsPendingEscrowRevenue(
      @Param("statuses") List<OrderStatus> statuses
  );

  long countByCreatedAtBetween(LocalDateTime startDate, LocalDateTime endDate);

  long countByStatusAndCreatedAtBetween(OrderStatus status, LocalDateTime startDate, LocalDateTime endDate);

  long countByStatusInAndCreatedAtBetween(Collection<OrderStatus> statuses, LocalDateTime startDate, LocalDateTime endDate);

  @Query("""
      SELECT COALESCE(SUM(o.subtotal - COALESCE(o.shopDiscountAmount, 0)), 0)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.status IN :revenueStatuses
        AND o.createdAt >= :startDate
        AND o.createdAt <= :endDate
      """)
  BigDecimal getRevenueByShopBetween(
      @Param("shopId") UUID shopId,
      @Param("revenueStatuses") List<OrderStatus> revenueStatuses,
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate);

  @Query("""
      SELECT COALESCE(SUM(o.subtotal - COALESCE(o.shopDiscountAmount, 0)), 0)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.status IN :statuses
        AND o.createdAt >= :startDate
        AND o.createdAt <= :endDate
      """)
  BigDecimal getEstimatedRevenueByShopBetween(
      @Param("shopId") UUID shopId,
      @Param("statuses") List<OrderStatus> statuses,
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate);

  long countByShopIdAndCreatedAtBetween(UUID shopId, LocalDateTime startDate, LocalDateTime endDate);

  long countByShopIdAndStatusAndCreatedAtBetween(UUID shopId, OrderStatus status, LocalDateTime startDate, LocalDateTime endDate);

  long countByShopIdAndStatusInAndCreatedAtBetween(UUID shopId, Collection<OrderStatus> statuses, LocalDateTime startDate, LocalDateTime endDate);

  @Query("""
      SELECT CAST(o.createdAt as LocalDate), COALESCE(SUM(o.total), 0), COUNT(o), COALESCE(SUM(o.platformCommission), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED
      GROUP BY CAST(o.createdAt as LocalDate)
      ORDER BY CAST(o.createdAt as LocalDate) ASC
  """)
  List<Object[]> getDailyPlatformGmvSince(@Param("startDate") LocalDateTime startDate);

  @Query("""
      SELECT CAST(o.createdAt as LocalDate), COALESCE(SUM(o.total), 0), COUNT(o), COALESCE(SUM(o.platformCommission), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED
      GROUP BY CAST(o.createdAt as LocalDate)
      ORDER BY CAST(o.createdAt as LocalDate) ASC
  """)
  List<Object[]> getDailyPlatformGmvBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT COALESCE(SUM(o.platformCommission), 0)
      FROM Order o
      WHERE o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
          OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED)
  """)
  BigDecimal getTotalPlatformCommissionBetween(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT COALESCE(SUM(o.platformCommission), 0)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
          OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED)
  """)
  BigDecimal getTotalPlatformCommissionByShopBetween(
      @Param("shopId") UUID shopId,
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT CAST(o.createdAt as LocalDate), COALESCE(SUM(o.subtotal), 0), COUNT(o)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.createdAt >= :startDate
        AND o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED
      GROUP BY CAST(o.createdAt as LocalDate)
      ORDER BY CAST(o.createdAt as LocalDate) ASC
  """)
  List<Object[]> getShopDailySalesSince(@Param("shopId") UUID shopId, @Param("startDate") LocalDateTime startDate);

  @Query("""
      SELECT CAST(o.createdAt as LocalDate), COALESCE(SUM(o.subtotal), 0), COUNT(o)
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.createdAt >= :startDate
        AND o.createdAt <= :endDate
        AND o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED
      GROUP BY CAST(o.createdAt as LocalDate)
      ORDER BY CAST(o.createdAt as LocalDate) ASC
  """)
  List<Object[]> getShopDailySalesBetween(
      @Param("shopId") UUID shopId,
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate
  );

  @Query("""
      SELECT COALESCE(SUM(o.total), 0)
      FROM Order o
      WHERE o.user.id = :userId
        AND (o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.DELIVERED
             OR o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED)
  """)
  BigDecimal getBuyerTotalSpent(@Param("userId") UUID userId);

  @Query("""
      SELECT COALESCE(SUM(o.discountAmount), 0)
      FROM Order o
      WHERE o.user.id = :userId
        AND o.status <> com.marketplace.ecommerce.order.valueObjects.OrderStatus.CANCELLED
  """)
  BigDecimal getBuyerTotalVoucherSaved(@Param("userId") UUID userId);

  boolean existsByShopIdAndStatusIn(UUID shopId, Collection<OrderStatus> statuses);

  @Query("""
      SELECT COUNT(o) > 0
      FROM Order o
      WHERE o.shop.id = :shopId
        AND o.status = com.marketplace.ecommerce.order.valueObjects.OrderStatus.COMPLETED
        AND (o.deliveredAt IS NULL OR o.deliveredAt > :coolingCutoff)
  """)
  boolean existsCompletedOrderWithinCoolingPeriod(@Param("shopId") UUID shopId, @Param("coolingCutoff") LocalDateTime coolingCutoff);
}

