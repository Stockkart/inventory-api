package com.inventory.shopvoucher.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.EntitlementException;
import com.inventory.common.exception.ValidationException;
import com.inventory.shopvoucher.api.ShopVouchers;
import com.inventory.shopvoucher.api.port.VoucherShopPort;
import com.inventory.shopvoucher.domain.model.ShopVoucher;
import com.inventory.shopvoucher.domain.model.VoucherCustomerUses;
import com.inventory.shopvoucher.domain.model.VoucherUse;
import com.inventory.shopvoucher.domain.repository.ShopVoucherRepository;
import com.inventory.shopvoucher.domain.repository.VoucherUseRepository;
import com.inventory.shopvoucher.rest.dto.request.CreateVoucherRequest;
import com.inventory.shopvoucher.rest.dto.response.VoucherListResponse;
import com.inventory.shopvoucher.rest.dto.response.VoucherResponse;
import com.inventory.plan.api.Entitlements;
import com.inventory.user.api.ShopPermissions;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** A shop's vouchers: the owner makes them, customers apply them on the cafe QR order page. */
@Service
public class ShopVoucherService implements ShopVouchers {

  private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  private static final Pattern CODE = Pattern.compile("[A-Z0-9-]{3,20}");
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  @Autowired
  private ShopVoucherRepository vouchers;

  @Autowired
  private VoucherUseRepository uses;

  @Autowired
  private Entitlements entitlements;

  @Autowired
  private ShopPermissions permissions;

  @Autowired
  private MongoTemplate mongo;

  @Autowired
  private VoucherShopPort shops;

  Clock clock = Clock.systemUTC();

  public VoucherResponse create(String shopId, String userId, CreateVoucherRequest request) {
    requireOwner(shopId, userId);
    if (!shops.sellsByQr(shopId)) {
      throw new ValidationException("Vouchers are for cafes with table QR ordering switched on");
    }
    validate(request);
    ShopVoucher voucher = new ShopVoucher();
    voucher.setCode(normalise(request.getCode()));
    voucher.setId(shopId + ":" + voucher.getCode());
    voucher.setShopId(shopId);
    voucher.setPercent(request.getPercent());
    voucher.setValue(request.getValue());
    voucher.setMaxDiscount(request.getPercent() ? request.getMaxDiscount() : null);
    voucher.setMinimumBill(request.getMinimumBill());
    voucher.setStartsOn(request.getStartsOn());
    voucher.setEndsOn(request.getEndsOn());
    voucher.setUsesLeft(request.getTotalUses());
    voucher.setUsesPerCustomer(request.getUsesPerCustomer());
    voucher.setShowToCustomers(!Boolean.FALSE.equals(request.getShowToCustomers()));
    voucher.setOfferText(StringUtils.hasText(request.getOfferText()) ? request.getOfferText().trim() : null);
    voucher.setActive(true);
    voucher.setCreatedBy(userId);
    voucher.setCreatedAt(clock.instant());
    try {
      vouchers.insert(voucher);
    } catch (DuplicateKeyException e) {
      throw new ValidationException("A voucher with this code already exists");
    }
    return response(voucher);
  }

  /** Every voucher of the shop, newest first: for the owner's screen. */
  public VoucherListResponse list(String shopId, String userId) {
    boolean manageable = permissions.hasOwnerAccess(shopId, userId) && shops.sellsByQr(shopId);
    if (!available(shopId)) {
      return new VoucherListResponse(false, manageable, List.of());
    }
    return new VoucherListResponse(true, manageable, vouchers.findByShopId(shopId).stream()
        .sorted(Comparator.comparing(ShopVoucher::getCreatedAt,
            Comparator.nullsLast(Comparator.reverseOrder())))
        .map(this::response)
        .toList());
  }

  public VoucherResponse setActive(String shopId, String userId, String code, Boolean active) {
    requireOwner(shopId, userId);
    if (active == null) {
      throw new ValidationException("Say whether the voucher is on or off");
    }
    ShopVoucher voucher = find(shopId, code);
    voucher.setActive(active);
    // only this field: a bill being completed may be counting a use at the same moment
    mongo.updateFirst(query(where("_id").is(voucher.getId())), Update.update("active", active),
        ShopVoucher.class);
    return response(voucher);
  }

  public void delete(String shopId, String userId, String code) {
    requireOwner(shopId, userId);
    ShopVoucher voucher = find(shopId, code);
    if (voucher.getUsedCount() > 0) {
      throw new ValidationException("This voucher has been used. Switch it off instead.");
    }
    vouchers.deleteById(voucher.getId());
  }

  @Override
  public Terms terms(String shopId, String code, String phone) {
    // a guest is not told about the shop's plan
    if (!available(shopId)) {
      throw new ValidationException("No voucher with this code");
    }
    ShopVoucher v = usable(shopId, code, phone);
    return new Terms(v.getCode(), v.isPercent(), v.getValue(), v.getMaxDiscount(), v.getMinimumBill());
  }

  @Override
  public void redeem(String shopId, String code, String purchaseId, String phone) {
    // without transactions a failed completion can leave its use behind
    VoucherUse earlier = uses.findById(purchaseId).orElse(null);
    if (earlier != null && earlier.getVoucherId().equals(shopId + ":" + normalise(code))) {
      return;
    }
    try {
      entitlements.requireFeature(shopId, PlanFeature.CRM_LOYALTY);
    } catch (EntitlementException e) {
      throw new ValidationException("Vouchers are not in your plan any more. Remove the voucher and try again.");
    }
    if (earlier != null) {
      release(earlier.getPurchaseId());
    }
    ShopVoucher voucher = usable(shopId, code, phone);
    String customer = StringUtils.hasText(phone) ? voucher.getId() + ":" + phone : null;
    if (customer != null) {
      countCustomer(customer, voucher.getUsesPerCustomer());
    }
    Update count = new Update().inc("usedCount", 1);
    var one = where("_id").is(voucher.getId());
    if (voucher.getUsesLeft() != null) {
      one = one.and("usesLeft").gt(0);
      count.inc("usesLeft", -1);
    }
    if (mongo.updateFirst(query(one), count, ShopVoucher.class).getModifiedCount() == 0) {
      uncountCustomer(customer);
      throw new ValidationException("This voucher has been used up");
    }
    uses.insert(new VoucherUse(purchaseId, shopId, voucher.getId(), phone, clock.instant()));
  }

  /** Checks the limit and counts in one write, so two orders at once cannot both pass it. */
  private void countCustomer(String customer, Integer limit) {
    var one = where("_id").is(customer);
    if (limit != null) {
      one = one.and("used").lt(limit);
    }
    Update add = new Update().inc("used", 1);
    try {
      mongo.upsert(query(one), add, VoucherCustomerUses.class);
    } catch (DuplicateKeyException e) {
      // the document exists: either at its limit, or another first order just made it
      if (mongo.updateFirst(query(one), add, VoucherCustomerUses.class).getModifiedCount() == 0) {
        throw new ValidationException("This customer has already used this voucher");
      }
    }
  }

  private void uncountCustomer(String customer) {
    if (customer != null) {
      mongo.updateFirst(query(where("_id").is(customer).and("used").gt(0)),
          new Update().inc("used", -1), VoucherCustomerUses.class);
    }
  }

  /** Removing the record comes first, so the same use can never be given back twice. */
  @Override
  public void release(String orderId) {
    VoucherUse use = mongo.findAndRemove(query(where("_id").is(orderId)), VoucherUse.class);
    if (use == null) {
      return;
    }
    mongo.updateFirst(query(where("_id").is(use.getVoucherId())), new Update().inc("usedCount", -1),
        ShopVoucher.class);
    mongo.updateFirst(query(where("_id").is(use.getVoucherId()).and("usesLeft").ne(null)),
        new Update().inc("usesLeft", 1), ShopVoucher.class);
    if (StringUtils.hasText(use.getPhone())) {
      uncountCustomer(use.getVoucherId() + ":" + use.getPhone());
    }
  }

  @Override
  public List<Offer> offers(String shopId) {
    if (!available(shopId)) {
      return List.of();
    }
    return vouchers.findByShopId(shopId).stream()
        .filter(v -> v.isShowToCustomers() && whyNot(v) == null)
        .map(v -> new Offer(v.getCode(), StringUtils.hasText(v.getOfferText()) ? v.getOfferText() : headline(v)))
        .toList();
  }

  private boolean available(String shopId) {
    try {
      entitlements.requireFeature(shopId, PlanFeature.CRM_LOYALTY);
      return true;
    } catch (EntitlementException e) {
      return false;
    }
  }

  private ShopVoucher usable(String shopId, String code, String phone) {
    ShopVoucher voucher = find(shopId, code);
    String why = whyNot(voucher);
    if (why != null) {
      throw new ValidationException(why);
    }
    if (voucher.getUsesPerCustomer() != null) {
      if (!StringUtils.hasText(phone)) {
        throw new ValidationException("Add the customer's phone to use this voucher");
      }
      VoucherCustomerUses used =
          mongo.findById(voucher.getId() + ":" + phone, VoucherCustomerUses.class);
      if (used != null && used.getUsed() >= voucher.getUsesPerCustomer()) {
        throw new ValidationException("This customer has already used this voucher");
      }
    }
    return voucher;
  }

  /** Why no bill can use it today, or null. */
  private String whyNot(ShopVoucher v) {
    LocalDate today = LocalDate.ofInstant(clock.instant(), INDIA);
    if (!v.isActive()) {
      return "This voucher is switched off";
    }
    if (v.getStartsOn() != null && today.isBefore(v.getStartsOn())) {
      return "This voucher starts on " + v.getStartsOn();
    }
    if (v.getEndsOn() != null && today.isAfter(v.getEndsOn())) {
      return "This voucher has ended";
    }
    if (v.getUsesLeft() != null && v.getUsesLeft() <= 0) {
      return "This voucher has been used up";
    }
    return null;
  }

  private ShopVoucher find(String shopId, String code) {
    return vouchers.findById(shopId + ":" + normalise(code))
        .orElseThrow(() -> new ValidationException("No voucher with this code"));
  }

  private static String normalise(String code) {
    return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
  }

  private void requireOwner(String shopId, String userId) {
    if (!permissions.hasOwnerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the shop owner can change vouchers");
    }
  }

  private static void validate(CreateVoucherRequest r) {
    if (r == null || r.getPercent() == null || r.getValue() == null || r.getValue().signum() <= 0
        || !CODE.matcher(normalise(r.getCode())).matches()) {
      throw new ValidationException(
          "Give a code of 3 to 20 letters, digits or hyphens, and an amount above zero");
    }
    if ((r.getPercent() && r.getValue().compareTo(HUNDRED) > 0)
        || negative(r.getMaxDiscount()) || negative(r.getMinimumBill())
        || (r.getTotalUses() != null && r.getTotalUses() < 1)
        || (r.getUsesPerCustomer() != null && r.getUsesPerCustomer() < 1)
        || (r.getStartsOn() != null && r.getEndsOn() != null && r.getEndsOn().isBefore(r.getStartsOn()))
        || (r.getOfferText() != null && r.getOfferText().length() > 120)) {
      throw new ValidationException("Check the voucher: at most 100%, no negative amounts, at least one "
          + "use, the end date after the start, offer text up to 120 letters");
    }
  }

  private static boolean negative(BigDecimal value) {
    return value != null && value.signum() < 0;
  }

  private static String headline(ShopVoucher v) {
    String off = v.getValue().stripTrailingZeros().toPlainString();
    String text = v.isPercent() ? off + "% off" : "₹" + off + " off";
    return v.getMinimumBill() == null || v.getMinimumBill().signum() == 0 ? text
        : text + " above ₹" + v.getMinimumBill().stripTrailingZeros().toPlainString();
  }

  private VoucherResponse response(ShopVoucher v) {
    return new VoucherResponse(v.getCode(), v.isPercent(), v.getValue(), v.getMaxDiscount(),
        v.getMinimumBill(), v.getStartsOn(), v.getEndsOn(), v.getUsesLeft(), v.getUsedCount(),
        v.getUsesPerCustomer(), v.isActive(), v.isShowToCustomers(), v.getOfferText(), whyNot(v) == null);
  }
}
