// ─── Auth ────────────────────────────────────────────────────────────────────

/** @deprecated phone+OTP login has been replaced with email/password. */
export interface PhoneLoginResponse {
  userId: string | null;
  phoneNumber: string;
  isNewUser: boolean;
}

/** @deprecated phone+OTP login has been replaced with email/password. */
export interface OtpVerifyResponse {
  userId: string;
  phoneNumber: string;
  token: string;
  isNewUser: boolean;
}

export interface RegisterPayload {
  email: string;
  password: string;
  firstName: string;
  lastName: string;
}

export interface EmailLoginPayload {
  email: string;
  password: string;
}

export interface AuthTokenResponse {
  userId: string;
  email: string;
  firstName: string;
  lastName: string;
  emailVerified: boolean;
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
  tokenType: string;
}

export interface MessageResponse {
  message: string;
}

// ─── Banner ───────────────────────────────────────────────────────────────────

/**
 * Which band of the landing page a banner fills. Mirrors the backend enum; a
 * banner with no slot is treated as HERO, where banners appeared before the
 * editorial bands existed.
 */
export type ApiBannerSlot =
  | 'HERO'
  | 'SPLIT_LEFT'
  | 'SPLIT_RIGHT'
  | 'GRID_1'
  | 'GRID_2'
  | 'GRID_3'
  | 'GRID_4'
  | 'CUSTOM_PROMO';

export interface ApiBanner {
  id: string;
  imageUrl: string;
  fromDate: string;
  toDate: string;
  promotionTitle: string;
  promotionDetails: string;
  slot: ApiBannerSlot;
  /** Button text; null hides the button. */
  ctaLabel: string | null;
  /** Button destination; null hides the button. */
  ctaLink: string | null;
  sortOrder: number;
  /** An upright picture for phones; null when the banner has only the wide one. */
  mobileImageUrl?: string | null;
}

// ─── Category ─────────────────────────────────────────────────────────────────

export interface ApiCategory {
  id: number;
  name: string;
  isActive: boolean;
  imageUrl?: string | null;
  /** URL for this category's own page, e.g. "erezer-pink" -> /erezer-pink. */
  slug?: string | null;
  showOnHome?: boolean;
  homeSortOrder?: number;
  /** The category directly above; absent for a main category. Subcategories go to any depth. */
  parentId?: number | null;
  parentName?: string | null;
  /** How far down it sits: 0 for a main category. */
  depth?: number;
  /** The whole way down to it: "Men › T-Shirts › Drop Shoulder". */
  path?: string | null;
}

// ─── Product ──────────────────────────────────────────────────────────────────

export interface ApiProduct {
  id: number;
  categoryId: number;
  /** Category name, resolved by the backend; absent on very old rows. */
  categoryName?: string | null;
  name: string;
  /** The shop's product code (TS-1006), shown under the name on the product page. */
  productCode?: string | null;
  description: string;
  price: number;
  discountPrice: number;
  /** True when the sale was given as an amount in taka, not a percentage. */
  saleByAmount?: boolean | null;
  imageUrl: string;
  isAvailable: boolean;
  isNewArrival?: boolean | null;

  /** The admin excluded this product from automatic discounts. */
  discountExcluded?: boolean | null;
  /** The product page shows the real stock quantity instead of labels (product + category settings). */
  showStockQuantity?: boolean | null;
  /** The admin excluded this product's whole category. Read-only here. */
  categoryDiscountExcluded?: boolean | null;

  /**
   * What this product costs to deliver, if the shop set it. Null means its
   * category's charge or the usual area price decides. 0 means free delivery.
   */
  shippingCharge?: number | null;
  /** What its category charges to deliver, used when the product sets none. */
  categoryShippingCharge?: number | null;
  /** Ways to pay this product can't be bought with (CASH, BKASH, CARD), from itself or its category. */
  blockedPaymentMethods?: string[] | null;

  // Phase 3 — clothing brand fields
  brand?: string | null;
  gender?: string | null;
  material?: string | null;
  careInstructions?: string | null;
  avgRating?: number;
  totalReviews?: number;
  stockQuantity?: number;

  /** The options this product comes in beyond size and fit - colour, and anything else. Empty for none. */
  options?: ApiProductOption[];
  /** The size chart this product's page shows (its own, its category's, or the default), by id in the size chart library. */
  effectiveSizeChartId?: number | null;
  /** The chart shown for Regular Fit; the same id when the product names no other. */
  effectiveRegularFitSizeChartId?: number | null;
  /** The chart each fit shows, by fit (DROP_SHOULDER → id): the product's own for it, else the fit's, else the product's. */
  effectiveFitSizeChartIds?: Record<string, number | null> | null;

  // Custom (made-to-order) sizing
  customSizeEnabled?: boolean | null;
  customSizeSurcharge?: number | null;
  customSizeNote?: string | null;
}

// ─── Variants & images (Phase 3) ────────────────────────────────────────────

export interface ApiVariant {
  id: number;
  productId: number;
  name: string | null;
  size: string | null;
  /** DROP_SHOULDER or REGULAR_FIT; null when the product has no fits. */
  fit?: string | null;
  /** "Drop Shoulder", for showing. */
  fitLabel?: string | null;
  sku: string | null;
  stockQuantity: number | null;
  priceOverride: number | null;
  /** The combination of the product's own options this variant is, as a key of ids; null when it has none. */
  optionKey?: string | null;
  /** That combination spelt out: Colour: Black, Sleeve: Long. */
  options?: ApiVariantOption[];
  /** "Black / Long"; null when the product has no options. */
  optionLabel?: string | null;
}

/** One choice a variant is made of. */
export interface ApiVariantOption {
  optionId: string;
  option: string;
  valueId: string;
  value: string;
  /** The swatch of a colour; null otherwise. */
  hex?: string | null;
}

/** One option of a product ("Colour") with its choices, as the product page offers them. */
export interface ApiProductOption {
  id: string;
  name: string;
  /** COLOUR shows a swatch for each choice. */
  kind: 'COLOUR' | 'TEXT';
  values: { id: string; value: string; hex?: string | null }[];
}

export interface ApiProductImage {
  id: number;
  productId: number;
  url: string;
  altText: string | null;
  sortOrder: number;
  isPrimary: boolean;
  /** The choice (a colour, usually) this picture belongs to; null for a picture that suits all of them. */
  optionValueId?: string | null;
}

export interface ApiStockStatus {
  productId: number;
  isAvailable?: boolean;        // original field (may be absent)
  stockStatus?: string;         // actual backend field: "IN_STOCK" | "OUT_OF_STOCK" | "LOW_STOCK"
  stockQuantity: number;
  lowStockThreshold?: number | null;
}

// ─── Home ─────────────────────────────────────────────────────────────────────

/**
 * One admin-promoted category band on the landing page, e.g. "Erezer Pink".
 * Products come bundled so the page still loads in a single request.
 */
export interface ApiHomeSection {
  categoryId: number;
  /** Category name, resolved by the backend; absent on very old rows. */
  categoryName?: string | null;
  name: string;
  slug: string | null;
  imageUrl: string | null;
  sortOrder: number;
  products: ApiProduct[];
}

export interface ApiHomeData {
  banners: ApiBanner[];
  categories: ApiCategory[];
  popularItems: ApiProduct[];
  featuredItems: ApiProduct[];
  newArrivalItems: ApiProduct[];
  homeSections?: ApiHomeSection[];
}

// ─── Cart ─────────────────────────────────────────────────────────────────────

/** Standard envelope the backend wraps most non-auth responses in. */
export interface ApiResponse<T> {
  success: boolean;
  message: string;
  data: T;
  timestamp: string;
}

/** Mirrors the backend CartItemDTO (the `data` payload of an ApiResponse). */
export interface ApiCartItem {
  cartItemId: string;
  productId: number;
  variantId: number | null;
  /** Her size of a couple product (his is variantId). */
  partnerVariantId?: number | null;
  productName: string;
  imageUrl: string | null;
  quantity: number;
  unitPrice: number;
  lineTotal: number;
  stockStatus: string;
}

/** Mirrors the backend CartResponseDTO. */
export interface ApiCartResponse {
  items: ApiCartItem[];
  cartSubtotal: number;
  cartGrandTotal: number;
}

export interface ApiCartValidation {
  valid: boolean;
  invalidItems: Array<{
    cartItemId: number;
    productId: string;
    reason: string;
  }>;
}

// ─── Address ──────────────────────────────────────────────────────────────────

export type AddressType = 'HOME' | 'WORK' | 'OTHER';

export interface ApiAddress {
  id: number;
  name: string;
  address: string;
  latitude: number;
  longitude: number;
  houseNumber: number | null;
  apartmentName: string | null;
  addressType: AddressType;
  consumerId: string;
}

export interface AddressPayload {
  name: string;
  address: string;
  latitude: number;
  longitude: number;
  houseNumber: number | null;
  apartmentName: string | null;
  addressType: AddressType;
}

// ─── Profile ──────────────────────────────────────────────────────────────────

export interface ApiProfile {
  id: string;
  phoneNumber: string;
  isActive: boolean;
  firstName: string;
  lastName: string;
  email: string;
  profileImage: string | null;
  latitude: number | null;
  longitude: number | null;
  createdAt: string;
  updatedAt: string;
  addresses: ApiAddress[];
}

export interface ProfileUpdatePayload {
  firstName: string;
  lastName: string;
  email: string;
  latitude: number | null;
  longitude: number | null;
}

// ─── Reviews ──────────────────────────────────────────────────────────────────

export interface ApiReview {
  reviewId: string;
  userId: string;
  userName: string;
  rating: number;
  comment: string;
  createdAt: string;
}

/** One page of a list, as the backend's paged endpoints return it. */
export interface ApiPage<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  /** Zero-based page number. */
  number: number;
  size: number;
}

/** What the shop list asks the server for. Every field is optional. */
export interface ApiProductBrowse {
  q?: string | null;
  categoryId?: number | null;
  gender?: string | null;
  brand?: string | null;
  maxPrice?: number | null;
  sort?: 'featured' | 'price-asc' | 'price-desc';
  page?: number;
  size?: number;
}

/** The shop's filter choices for the current search and category. */
export interface ApiProductFacets {
  genders: string[];
  brands: string[];
  /** Highest price shown; null when nothing matches. */
  maxPrice: number | null;
}

export interface ApiReviewPage {
  content: ApiReview[];
  pageable: { pageNumber: number; pageSize: number };
  totalElements: number;
  totalPages: number;
  last: boolean;
  first: boolean;
}

export interface ApiRatingSummary {
  productId: number;
  avgRating: number;
  totalReviews: number;
  starBreakdown: Record<string, number>;
}

export interface SubmitReviewPayload {
  userId: string;
  orderId: string;
  rating: number;
  comment: string;
}

export interface UpdateReviewPayload {
  userId: string;
  rating: number;
  comment: string;
}

// ─── Checkout / Order Create ──────────────────────────────────────────────────

export interface OrderItemPayload {
  productId: number;
  quantity: number;
  variantId: number | null;
  /** Her size of a couple product (his is variantId). */
  partnerVariantId?: number | null;
  /** JSON of custom (made-to-order) measurements; present only for custom lines. */
  customMeasurements?: string | null;
}

export interface CreateOrderPayload {
  deliveryAddress: string;
  phone?: string;
  paymentMethod: string;
  shopId: number;
  deliveryCharge: number;
  latitude: number | null;
  longitude: number | null;
  items: OrderItemPayload[];
  // Phase 4 additions
  couponCode?: string;
  shippingZoneId?: number;
  /** When set, the items are priced as this bundle offer (server-enforced). */
  bundleId?: string;
}

// ─── Phase 4: shipping, coupons, quote, bKash ───────────────────────────────

export interface ShippingZone {
  id: number;
  code: string;
  displayName: string;
  countryCode: string;
  flatFee: number;
  isDefault: boolean;
  isActive: boolean;
}

export type CouponDiscountType = 'PERCENT' | 'FLAT' | 'FREE_SHIPPING';

export interface CouponValidateRequest {
  code: string;
  cartSubtotal: number;
  userId?: string;
}

export interface CouponValidateResponse {
  valid: boolean;
  code: string | null;
  discountType: CouponDiscountType | null;
  discountAmount: number;
  removesShipping: boolean;
  reason: string | null;
}

export interface CheckoutQuoteRequest {
  items: OrderItemPayload[];
  shippingZoneId?: number;
  deliveryAddress?: string;
  couponCode?: string;
  userId?: string;
  /** When set, the quote prices the items as this bundle offer. */
  bundleId?: string;
}

// ─── Bundle offers ("Buy X Get Y") ───────────────────────────────────────────

/** A curated product a customer can pick for a bundle slot. */
export interface BundleProduct {
  id: number;
  name: string;
  price: number;
  discountPrice: number;
  imageUrl: string | null;
  stockQuantity: number;
}

export interface ApiBundleOffer {
  id: string;
  name: string;
  label: string | null;
  description: string | null;
  /** FIXED_PRICE ("Any 3 for ৳999"), BUY_X_GET_Y, or QUANTITY_DISCOUNT ("buy 2 save 10%, buy 3 save 15%"). */
  offerType?: 'FIXED_PRICE' | 'BUY_X_GET_Y' | 'QUANTITY_DISCOUNT';
  /** The offer in words, ready to show. */
  headline?: string | null;
  /** The steps of a quantity discount, smallest quantity first; empty for the other kinds. */
  tiers?: { quantity: number; percentOff: number }[];
  /** The fewest and the most items the customer picks: the same, except for a quantity discount. */
  minItems?: number;
  maxItems?: number;
  buyCount: number;
  getCount: number;
  slots: number;
  /** One price for the whole bundle. 0 for a quantity discount, which has no one price. */
  bundlePrice: number;
  compareAtPrice: number | null;
  savings: number | null;
  isActive: boolean;
  featured: boolean;
  sortOrder: number;
  images: string[];
  products: BundleProduct[];
}

export interface CheckoutQuoteResponse {
  subtotal: number;
  shippingFee: number;
  taxAmount: number;
  discountAmount: number;
  customSurcharge?: number | null;
  total: number;
  shippingZoneId: number | null;
  shippingZoneName: string | null;
  couponCode: string | null;
  couponDiscountType: CouponDiscountType | null;
  couponMessage: string | null;
  couponApplied: boolean;
  /** Why shipping is free: FREE_ALL, OFFER or COUPON; null when it is charged. */
  freeShippingReason?: 'FREE_ALL' | 'OFFER' | 'COUPON' | null;
  /** The free-shipping offer's minimum while the offer is on. */
  freeShippingOfferMin?: number | null;
  /** The ways to pay this basket may use: the shop's switches narrowed by each product's. */
  allowedPaymentMethods?: ('CASH' | 'BKASH' | 'CARD')[] | null;
  /** Why no way to pay fits this basket (its items must be ordered separately); null otherwise. */
  paymentMessage?: string | null;
}

export interface BkashPaymentResponse {
  status: 'Initiated' | 'Completed' | 'Failed' | 'Cancelled';
  paymentId: string;
  bkashURL: string;
  trxId: string | null;
  amount: number;
  currency: string;
  merchantInvoiceNumber: string;
  errorMessage: string | null;
}

// ─── Phase 5: returns + contact ─────────────────────────────────────────────

export type ReturnStatus = 'REQUESTED' | 'APPROVED' | 'REJECTED' | 'PICKED_UP' | 'REFUNDED';

export type ReturnReason =
  | 'WRONG_SIZE'
  | 'DEFECTIVE'
  | 'NOT_AS_DESCRIBED'
  | 'CHANGED_MIND'
  | 'OTHER';

export type ReturnItemCondition = 'SEALED' | 'OPENED' | 'DAMAGED' | 'OTHER';

export interface ReturnItemRequest {
  orderItemId: string;
  quantity: number;
  condition?: ReturnItemCondition;
}

export interface ReturnRequestPayload {
  reason: ReturnReason;
  customerNotes?: string;
  items: ReturnItemRequest[];
}

export interface ReturnItem {
  id: string;
  orderItemId: string;
  productId: number | null;
  productName: string | null;
  quantity: number;
  condition: ReturnItemCondition | null;
  lineRefundAmount: number | null;
}

export interface ReturnPhoto {
  id: number;
  url: string;
  caption: string | null;
}

export interface ReturnRequestResponse {
  id: string;
  orderId: string;
  userId: string | null;
  customerEmail: string | null;
  status: ReturnStatus;
  reason: ReturnReason;
  customerNotes: string | null;
  adminNotes: string | null;
  refundAmount: number | null;
  requestedAt: string;
  decidedAt: string | null;
  decidedBy: string | null;
  pickedUpAt: string | null;
  refundedAt: string | null;
  items: ReturnItem[];
  photos: ReturnPhoto[];
}

export interface ContactMessagePayload {
  name: string;
  email: string;
  subject?: string;
  message: string;
  orderId?: string;
}

// ─── Phase 6: newsletter ─────────────────────────────────────────────────────

export interface NewsletterSubscribePayload {
  email: string;
  source?: string;
}

// ─── Orders ───────────────────────────────────────────────────────────────────

export interface ApiOrderItem {
  id: string;
  productId: number;
  productName: string;
  imageUrl: string | null;
  quantity: number;
  priceAtOrder: number;
  variantId: number | null;
  variantName: string | null;
  variantSize: string | null;
}

export interface ApiOrder {
  id: string;
  /** What the customer sees and tracks by, e.g. EZ-482915. */
  orderNumber?: string | null;
  clientId: string;
  riderId: string | null;
  deliveryAddress: string;
  totalAmount: number;
  paymentMethod: string;
  /** bKash orders only: PAID, FAILED (last try failed or cancelled) or PENDING (not paid yet). */
  paymentState?: 'PAID' | 'FAILED' | 'PENDING' | null;
  /** bKash's transaction id and when it was paid (bKash orders, once paid). */
  bkashTrxId?: string | null;
  bkashPaidAt?: string | null;
  /** Money sent back to the customer's bKash wallet so far. */
  bkashRefunded?: number | null;
  paymentId: string | null;
  orderStatus: string;
  shopId: number | null;
  createdAt: string;
  deliveryCharge: number;
  latitude: number | null;
  longitude: number | null;
  orderItems: ApiOrderItem[];

  // Phase 2 additive fields
  courierName?: string | null;
  trackingNumber?: string | null;
  cancellationReason?: string | null;
  cancelledAt?: string | null;
  customerEmail?: string | null;
  customerName?: string | null;
  customerPhone?: string | null;
}

// ─── Order status (Phase 2) ──────────────────────────────────────────────────

export type OrderStatus =
  | 'PLACED'
  | 'ACCEPTED'
  | 'IN_PRODUCTION'
  | 'PROCESSING'
  | 'SHIPPED'
  | 'OUT_FOR_DELIVERY'
  | 'DELIVERED'
  | 'CANCELLED'
  | 'RETURNED'
  /** @deprecated legacy alias for PLACED */
  | 'PENDING';

export interface OrderStatusHistoryEntry {
  id: string;
  orderId: string;
  fromStatus: string | null;
  toStatus: string;
  note: string | null;
  changedBy: string | null;
  createdAt: string;
}

export interface OrderTracking {
  orderId: string;
  currentStatus: OrderStatus;
  courierName: string | null;
  trackingNumber: string | null;
  /** The courier's tracking page for the parcel, when known. */
  trackingUrl?: string | null;
  history: OrderStatusHistoryEntry[];
  allowedCustomerNextStates: OrderStatus[];
}

export interface CancelOrderPayload {
  reason?: string;
}

export interface GuestOrderPayload {
  email: string;
  firstName: string;
  lastName: string;
  deliveryAddress: string;
  phone?: string;
  paymentMethod: string;
  shopId: number;
  shippingFee?: number;
  items: OrderItemPayload[];
  couponCode?: string;
  shippingZoneId?: number;
  bundleId?: string;
}

/** Track Order: progress and items only - nothing about the person. */
export interface PublicOrderTracking {
  orderNumber: string;
  status: string;
  placedAt: string | null;
  steps: { status: string; at: string }[];
  courierName: string | null;
  courierTrackingNumber: string | null;
  items: { name: string | null; imageUrl: string | null; size: string | null; quantity: number; unitPrice: number; lineTotal: number }[];
  subtotal: number | null;
  discount: number | null;
  shipping: number | null;
  total: number | null;
  paymentMethod: string | null;
  /** bKash orders only: PAID, FAILED or PENDING. */
  paymentState?: 'PAID' | 'FAILED' | 'PENDING' | null;
  /** bKash money sent back to the customer, if any. */
  refunded?: number | null;
}

export interface AdminStatusUpdatePayload {
  status: OrderStatus;
  note?: string;
  courierName?: string;
  trackingNumber?: string;
}

// ─── Store settings & active discounts (Phase 9) ────────────────────────────

export interface ApiSizeChartCell {
  cm: number | null;
  inch: number | null;
}

export interface ApiSizeChartRow {
  size: string;
  cells: ApiSizeChartCell[];
}

export interface ApiSizeChart {
  columns: string[];
  rows: ApiSizeChartRow[];
}

/** One of the shop's own pages ("Our Mission", "Our Values"), read at /pages/<slug>. */
export interface ApiContentPage {
  id: number;
  slug: string;
  title: string;
  /** A small line above the title. */
  eyebrow: string | null;
  /** The opening; paragraphs are separated by an empty line. */
  intro: string | null;
  heroImageUrl: string | null;
  sections: { heading: string | null; body: string | null; imageUrl: string | null }[];
  /** The line the page ends on. */
  closing: string | null;
  ctaLabel: string | null;
  ctaLink: string | null;
  showInFooter: boolean;
  isActive: boolean;
}

/** One chart of the shop's size chart library. */
/** One size of a size finder table: the tallest height (inches) and heaviest weight (kg) it suits; null for "anything above". */
export interface ApiSizeFinderRule {
  size: string;
  heightUpToIn: number | null;
  weightUpToKg: number | null;
}

export interface ApiSizeFinderTable {
  enabled: boolean;
  rules: ApiSizeFinderRule[];
}

/** The admin's size finder ("Don't know your size?"): a shop-wide switch, a table for products with no fit, one per fit. */
export interface ApiSizeFinder {
  enabled: boolean;
  general: ApiSizeFinderTable;
  fits: Record<string, ApiSizeFinderTable>;
}

export interface ApiSizeChartEntry {
  id: number;
  name: string;
  chart: ApiSizeChart;
  isDefault: boolean;
}

export interface ApiBrandStory {
  eyebrow: string | null;
  heading: string | null;
  body: string | null;
  ctaLabel: string | null;
  ctaLink: string | null;
  /** The shop's social accounts, in the order to show them. Missing from an older backend. */
  socials?: ApiSocialLink[] | null;
  /** The first of `socials`, from when there could only be one. */
  socialHandle: string | null;
  socialUrl: string | null;
  images: string[];
}

/** One social account: the name to show, and where it leads (if anywhere). */
export interface ApiSocialLink {
  handle: string;
  url: string | null;
}

export interface ApiFooterLink {
  label: string;
  url: string;
}

export interface ApiFooterColumn {
  title: string;
  links: ApiFooterLink[];
}

export interface ApiFooterPromise {
  icon: string | null;
  title: string | null;
  description: string | null;
}

export interface ApiFooterOutlet {
  imageUrl: string | null;
  name: string | null;
  address: string | null;
  phone: string | null;
  /** The outlet's own Google Maps link; without it the name and address are searched for. */
  mapUrl?: string | null;
}

export interface ApiFooter {
  brandName: string | null;
  blurb: string | null;
  columns: ApiFooterColumn[];
  promises: ApiFooterPromise[] | null;
  outlets: ApiFooterOutlet[] | null;
  copyright: string | null;
  tagline: string | null;
}

export interface ApiMarquee {
  enabled: boolean;
  items: string[];
}

export interface ApiHighlight {
  icon: string | null;
  value: string | null;
  label: string | null;
  description: string | null;
}

/**
 * The sections of the home page below the top banner, named as the backend
 * names them. In the order the page was originally built.
 */
export const HOME_SECTIONS = [
  'SPLIT_BAND', 'TILE_GRID', 'CUSTOM_DESIGN_PROMO', 'FLASH_SALE', 'FEATURED_BUNDLE', 'SHOP_BY_CATEGORY',
  'HIGHLIGHTS', 'NEW_ARRIVALS', 'FEATURED_PRODUCTS', 'CATEGORY_COLLECTIONS', 'MARQUEE', 'RECENTLY_VIEWED',
  'OUR_STORY', 'NEWSLETTER',
] as const;
export type HomeSectionKey = (typeof HOME_SECTIONS)[number];

/** One home page section in the shop's chosen layout. */
export interface ApiHomeLayoutSection {
  key: string;
  enabled: boolean;
}

export interface ApiStoreSettings {
  /**
   * Which home page sections to show, top to bottom (Admin → Home page layout).
   * Missing from an older backend, in which case the page is shown as built.
   */
  homeLayout?: ApiHomeLayoutSection[] | null;
  returnPolicyText: string | null;
  exchangeWindowDays: number | null;
  supportPhone: string | null;
  supportEmail: string | null;
  supportHours: string | null;
  sizeChart: ApiSizeChart | null;
  /** A size chart for each fit, keyed DROP_SHOULDER and REGULAR_FIT; a fit without rows uses sizeChart. */
  fitSizeCharts?: Record<string, ApiSizeChart> | null;
  brandStory: ApiBrandStory | null;
  footer: ApiFooter | null;
  marquee: ApiMarquee | null;
  highlights: ApiHighlight[] | null;
  paymentCodEnabled: boolean | null;
  paymentBkashEnabled: boolean | null;
  paymentCardEnabled: boolean | null;
  /** Promo codes on or off for the whole shop; null means on. */
  couponsEnabled?: boolean | null;
  /** The About Us page, written in Admin -> Settings -> About page. */
  aboutPage?: ApiAboutPage | null;
  /** Shipping rules set on the admin Shipping page. Off / null: shipping is charged. */
  shippingFreeAll?: boolean | null;
  shippingOfferEnabled?: boolean | null;
  shippingOfferMin?: number | null;
  /** Meta Pixel ID set in the admin panel; null when reporting is off. */
  metaPixelId?: string | null;
}

export interface ApiAboutSection {
  heading: string | null;
  body: string | null;
  imageUrl: string | null;
}

export interface ApiAboutPage {
  title: string | null;
  intro: string | null;
  heroImageUrl: string | null;
  sections: ApiAboutSection[] | null;
  ctaLabel: string | null;
  ctaLink: string | null;
}

export type ApiDiscountScope = 'PRODUCT' | 'CATEGORY' | 'GLOBAL';
export type ApiDiscountType = 'PERCENT' | 'FLAT';

/** The in-store showcase screen's settings (admin Settings → Showcase screen). */
export interface ApiShowcaseSettings {
  enabled: boolean;
  slideSeconds: number;
  /** NEW: new arrivals first; ALL: every product; PICKED: only productIds, in that order. */
  productMode: 'NEW' | 'ALL' | 'PICKED';
  productIds: number[];
  showQr: boolean;
}

export interface ApiActiveDiscount {
  id: string;
  name: string;
  scope: ApiDiscountScope;
  discountType: ApiDiscountType;
  discountValue: number | null;
  targetId: number | null;
  stackable: boolean;
  priority: number;
}

// ─── Flash sale (time-boxed promotional campaign) ────────────────────────────

/**
 * A single, currently-running flash-sale campaign surfaced by
 * {@code GET /api/flash-sale}. The endpoint returns the active campaign, or an
 * empty body / 204 when none is running (the storefront then hides the widget
 * and the Flash Sale page falls back to an empty state).
 *
 * `discountType`/`discountValue` describe the headline offer ("20% OFF on all
 * items"); `products` are the items included in the sale, each carrying its own
 * `price`/`discountPrice` so cards can show the strike-through. `endsAt` is an
 * ISO-8601 instant that drives the live countdown. `couponCode`/`minSpend`
 * power the optional "copy code" banner.
 */
export interface ApiFlashSale {
  id: string;
  name: string;                       // e.g. "Black Friday"
  label: string | null;              // small eyebrow, e.g. "Limited time"
  discountType: ApiDiscountType;     // PERCENT | FLAT
  discountValue: number;             // 20 (percent) or 50 (flat ৳)
  endsAt: string;                    // ISO-8601 — countdown target
  startsAt?: string | null;
  couponCode?: string | null;        // optional "copy code" pill
  minSpend?: number | null;          // optional min order for the coupon
  featured?: boolean | null;         // shown in the landing-page widget
  products: ApiProduct[];
}

// ─── Custom design studio ────────────────────────────────────────────────────

/** The four garment mockup images (one per canvas view) for a colourway. */
export interface CustomDesignImages {
  front: string | null;
  back: string | null;
  leftSleeve: string | null;
  rightSleeve: string | null;
}

export interface CustomDesignColor {
  name: string;
  hex: string;
  images: CustomDesignImages;
}

export interface CustomDesignItem {
  name: string;
  category: string | null;
  sizes: string[];
  printTechniques: string[];
  colors: CustomDesignColor[];
}

export interface CustomDesignLogo {
  name: string;
  url: string;
}

/** Response of GET /api/custom-design/assets — everything the studio renders. */
export interface CustomDesignAssets {
  items: CustomDesignItem[];
  logos: CustomDesignLogo[];
}

/** The four canvas views, in display order. */
export type CustomDesignView = 'front' | 'back' | 'leftSleeve' | 'rightSleeve';

/** JSON part of the multipart "Submit for Price" request. */
export interface CustomOrderRequest {
  firstName: string;
  lastName: string;
  phone: string;
  email: string;
  shippingAddress: string;
  apartment?: string;
  city: string;
  zipCode?: string;
  country: string;
  notes: string;                 // rich-text HTML (size-wise qty + technique)
  itemName?: string;
  colorName?: string;
  size?: string;
  printTechnique?: string;
  designJson?: string;           // serialized per-view fabric state
}

export interface CustomOrderImageRef {
  view: string;
  url: string;
}

/** Response of POST /api/custom-design/requests. */
export interface CustomOrderResponse {
  id: string;
  reference: string;
  status: string;
  images: CustomOrderImageRef[];
}

export interface CustomDesignDraft {
  id: string;
  name: string;
  itemName: string | null;
  colorName: string | null;
  thumbnailUrl: string | null;
  designJson: string | null;
  shareToken: string | null;
  updatedAt: string | null;
}

export interface SaveDraftPayload {
  name: string;
  itemName?: string;
  colorName?: string;
  thumbnailUrl?: string;
  designJson: string;
}
