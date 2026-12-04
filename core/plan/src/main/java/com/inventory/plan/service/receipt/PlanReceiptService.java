package com.inventory.plan.service.receipt;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.service.PdfFont;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.service.receipt.PlanReceiptView.Line;
import com.inventory.plan.service.receipt.PlanReceiptView.Total;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.PlanValidator;
import com.inventory.user.service.ShopServiceAdapter;
import com.inventory.user.service.ShopServiceAdapter.ShopSummary;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Builds the payment receipt PDF of a paid plan or add-on order: a Thymeleaf page converted with
 * the shared {@link HtmlToPdfConverter}. It prints what the order stored; the only split is the GST
 * rows shared with the result page ({@link PlanOrderGst}).
 */
@Service
public class PlanReceiptService {

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
  private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH);
  private static final String TEMPLATE = "plan/payment-receipt";
  private static final String DASH = "—";
  private static final String MINUS = "−";
  private static final String FONT_DIR = "/plan/receipt/fonts/";
  private static final String LOGO = "/plan/receipt/stockkart-logo.png";
  private static final Map<String, String> METHOD_LABELS = Map.of(
      "upi", "UPI",
      "card", "Card",
      "netbanking", "Net banking",
      "wallet", "Wallet",
      "emi", "EMI",
      "cardless_emi", "Cardless EMI",
      "paylater", "Pay later");

  @Autowired
  private PlanPaymentOrderRepository planPaymentOrderRepository;

  @Autowired
  private PlanTransactionRepository planTransactionRepository;

  @Autowired
  private PlanValidator planValidator;

  @Autowired
  private PlanOrderGst orderGst;

  @Autowired
  private PlanReceiptNumberService receiptNumberService;

  @Autowired
  private ShopServiceAdapter shopServiceAdapter;

  @Autowired
  private TemplateEngine templateEngine;

  @Autowired
  private HtmlToPdfConverter pdfConverter;

  /**
   * The receipt of this shop's order. An order whose payment has not gone through has none; an
   * order that is paid but was never numbered (a crash between the two) takes its number now.
   */
  public PlanReceipt render(String shopId, String orderId) {
    planValidator.validateOrderRef(shopId, orderId);
    PlanPaymentOrder order = planPaymentOrderRepository.findByIdAndShopId(orderId, shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Plan payment order", "id", orderId));
    if (!PlanPaymentConstants.RECEIPT_STATUSES.contains(order.getStatus())) {
      throw new BaseException(ErrorCode.RECEIPT_NOT_AVAILABLE, ErrorCode.RECEIPT_NOT_AVAILABLE.getMessage());
    }
    String receiptNumber = receiptNumberService.assignIfMissing(order);
    PlanReceiptView view = view(order, shopServiceAdapter.getShopSummary(shopId), receiptNumber);
    return new PlanReceipt(receiptNumber, pdf(view));
  }

  PlanReceiptView view(PlanPaymentOrder order, ShopSummary shop, String receiptNumber) {
    boolean walletPaid = PlanPaymentConstants.PROVIDER_WALLET.equals(order.getProvider());
    Instant validTill = granted(order) ? validTill(order) : null;
    var gst = orderGst.forOrder(order);

    List<Total> totals = new ArrayList<>();
    if (order.getSubtotal() != null) {
      totals.add(new Total("Subtotal", rupees(order.getSubtotal()), false));
    }
    addDeduction(totals, "Discount", order.getDiscountTotal());
    addDeduction(totals, "Wallet credit", order.getWalletCredit());
    addDeduction(totals, "Upgrade credit", order.getUpgradeCredit());
    gst.ifPresent(split -> {
      totals.add(new Total("Taxable value", rupees(split.taxable()), false));
      totals.add(new Total("GST (" + percent(split.ratePercent()) + "%)", rupees(split.gst()), false));
    });
    totals.add(new Total("Total paid", rupees(order.getAmount()), true));

    boolean refunded = order.getRefundedAmount() != null && order.getRefundedAmount().signum() > 0;
    String refundedText = null;
    if (refunded) {
      refundedText = "Refunded " + rupees(order.getRefundedAmount())
          + (order.getRefundedAt() != null ? " on " + date(order.getRefundedAt()) : "");
    }

    return new PlanReceiptView(
        receiptNumber,
        blankToNull(shop != null ? shop.getName() : null),
        blankToNull(shop != null ? shop.getGstin() : null),
        blankToNull(shop != null ? shop.getPhone() : null),
        order.getPaidAt() != null ? DATE_TIME.format(order.getPaidAt().atZone(IST)) : null,
        method(order),
        walletPaid ? null : blankToNull(order.getProviderPaymentId()),
        lines(order, validTill),
        totals,
        refundedText,
        gst.isPresent());
  }

  String html(PlanReceiptView view) {
    Context context = new Context();
    context.setVariable("view", view);
    context.setVariable("logoDataUri", logoDataUri());
    return templateEngine.process(TEMPLATE, context);
  }

  byte[] pdf(PlanReceiptView view) {
    try {
      return pdfConverter.convert(html(view), List.of(
          new PdfFont("Noto Sans", 400, () -> resource(FONT_DIR + "NotoSans-Regular.ttf")),
          new PdfFont("Noto Sans", 700, () -> resource(FONT_DIR + "NotoSans-Bold.ttf"))));
    } catch (IOException e) {
      throw new UncheckedIOException("Could not build the receipt PDF", e);
    }
  }

  private List<Line> lines(PlanPaymentOrder order, Instant validTill) {
    String tail = validTill != null ? " · valid till " + date(validTill) : "";
    if (order.getItems() == null || order.getItems().isEmpty()) {
      String name = order.getPlanName() != null ? order.getPlanName() : "StockKart plan";
      String amount = rupees(order.getAmount());
      return List.of(new Line(name, null, "1", amount, DASH, amount));
    }
    List<Line> lines = new ArrayList<>();
    for (OrderLine item : order.getItems()) {
      lines.add(new Line(
          item.getName() != null ? item.getName() : DASH,
          lineSub(order, item) + tail,
          String.valueOf(item.getQuantity() > 0 ? item.getQuantity() : 1),
          rupees(item.getUnitPrice()),
          item.getDiscount() != null && item.getDiscount().signum() > 0 ? MINUS + rupees(item.getDiscount()) : DASH,
          rupees(item.getLineTotal())));
    }
    return lines;
  }

  private static String lineSub(PlanPaymentOrder order, OrderLine item) {
    if ("PLAN".equals(item.getType())) {
      return order.getDurationMonths() != null ? "Plan · " + order.getDurationMonths() + " months" : "Plan";
    }
    return "Add-on";
  }

  /** Paid in a way the plan was granted, so its term end is known. */
  private static boolean granted(PlanPaymentOrder order) {
    return PlanPaymentConstants.STATUS_FULFILLED.equals(order.getStatus())
        || PlanPaymentConstants.STATUS_REFUNDED.equals(order.getStatus());
  }

  /** The granted term's end (from the grant record), else an add-on order's own; same source as the result page. */
  private Instant validTill(PlanPaymentOrder order) {
    return planTransactionRepository.findFirstByPaymentOrderId(order.getId())
        .map(PlanTransaction::getTermEndsAt)
        .orElse(order.getTermEndsAt());
  }

  private static String method(PlanPaymentOrder order) {
    if (PlanPaymentConstants.PROVIDER_WALLET.equals(order.getProvider())) {
      return "StockKart wallet";
    }
    String raw = order.getPaymentMethod();
    if (raw == null || raw.isBlank()) {
      return "Razorpay";
    }
    String key = raw.toLowerCase(Locale.ROOT);
    String label = METHOD_LABELS.get(key);
    if (label == null) {
      String spaced = key.replace('_', ' ');
      label = Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }
    return label + " (Razorpay)";
  }

  private static void addDeduction(List<Total> totals, String label, BigDecimal amount) {
    if (amount != null && amount.signum() > 0) {
      totals.add(new Total(label, MINUS + rupees(amount), false));
    }
  }

  /** {@code ₹1,234.50} with Indian digit grouping. */
  static String rupees(BigDecimal amount) {
    if (amount == null) {
      return DASH;
    }
    NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
    format.setMinimumFractionDigits(2);
    format.setMaximumFractionDigits(2);
    return "₹" + format.format(amount);
  }

  private static String percent(BigDecimal rate) {
    return rate.stripTrailingZeros().toPlainString();
  }

  private static String date(Instant at) {
    return DATE.format(at.atZone(IST));
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static InputStream resource(String path) {
    return PlanReceiptService.class.getResourceAsStream(path);
  }

  private static String logoDataUri() {
    try (InputStream in = resource(LOGO)) {
      return "data:image/png;base64," + Base64.getEncoder().encodeToString(in.readAllBytes());
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read the StockKart logo", e);
    }
  }
}
