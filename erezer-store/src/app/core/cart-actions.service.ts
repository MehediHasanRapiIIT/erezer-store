import { computed, inject, Injectable, signal } from '@angular/core';
import { catchError, forkJoin, map, Observable, of, shareReplay, switchMap, tap } from 'rxjs';
import { ApiService } from './api.service';
import { ApiCartItem, ApiProduct, ApiVariant } from './api.models';
import { AuthService } from './auth.service';
import { EcommerceStore } from './store/ecommerce.store';
import { DiscountsStore } from './store/discounts.store';
import { PixelService } from './pixel.service';
import { baseProductPrice, effectiveUnitPrice, isDiscountExcluded, ownPriceAfterSale } from './discount-pricing';

/**
 * What a variant is called on a cart line: its combination of the product's own
 * options, its fit and its size, from whichever of those it has - "Black / Long
 * / Drop Shoulder / M". "One Size" for a product with nothing to choose.
 */
export function variantLabel(variant: ApiVariant | null | undefined): string {
  if (!variant) return 'One Size';
  const size = variant.size ?? (variant.optionLabel ? '' : 'One Size');
  const fit = variant.fit ? variant.fitLabel ?? variant.fit : '';
  return [variant.optionLabel, fit, size].filter(Boolean).join(' / ');
}

/** What happened when a product was added from a suggestion. */
/** 'open-product': a couple product needs his and her size, chosen on its page. */
/** 'at-stock': all there is of it is already in the cart. */
export type QuickAddResult = 'added' | 'choose-size' | 'unavailable' | 'at-stock' | 'failed' | 'open-product';

/** A couple product ("his & her"): its sizes are chosen for him and for her on its page. */
export function isCoupleProduct(variants: ApiVariant[]): boolean {
  return variants.some((v) => (v.options ?? []).some((o) => o.optionId === 'couple'));
}

/**
 * Cart changes shared by the cart page and the cart side panel, so both keep a
 * signed-in customer's server cart in step with what they see. Guests' carts
 * live in the browser only.
 */
@Injectable({ providedIn: 'root' })
export class CartActionsService {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);
  private readonly store = inject(EcommerceStore);
  private readonly discounts = inject(DiscountsStore);
  private readonly pixel = inject(PixelService);

  /** productId|variantId → the server's cart line id, needed to change or remove it. */
  private serverIds = new Map<string, string>();

  /** Each product's sizes, once looked up: to know which cart lines still need one. */
  readonly variantsByProduct = signal<Record<string, ApiVariant[]>>({});
  private readonly variantsLoading = new Set<string>();
  private readonly productCache = new Map<string, Observable<ApiProduct>>();

  /**
   * The cart lines still waiting for their size: added from a list ("Add to
   * cart" on a card) for a product that comes in sizes. The checkout asks for
   * them before it lets the order be placed.
   */
  readonly linesNeedingSize = computed(() => {
    const known = this.variantsByProduct();
    return this.store.cart().filter((l) => this.needsSize(l, known));
  });

  /** A line with no size yet for a product that has sizes (or colours) to choose from. */
  needsSize(line: { productId: string; variantId: number | null; customMeasurements?: string | null },
            known = this.variantsByProduct()): boolean {
    if (line.variantId != null || line.customMeasurements) return false;
    return (known[line.productId] ?? []).some((v) => !!v.size || !!v.optionLabel);
  }

  /** Looks up a product's sizes once, for {@link needsSize}. */
  ensureVariants(productId: string): void {
    if (this.variantsByProduct()[productId] || this.variantsLoading.has(productId)) return;
    this.variantsLoading.add(productId);
    this.api.getProductVariants(Number(productId)).pipe(catchError(() => of([] as ApiVariant[]))).subscribe((variants) => {
      this.variantsLoading.delete(productId);
      this.variantsByProduct.update((all) => ({ ...all, [productId]: variants }));
    });
  }

  private productOf(productId: string): Observable<ApiProduct> {
    let p = this.productCache.get(productId);
    if (!p) {
      p = this.api.getProductById(Number(productId)).pipe(shareReplay(1));
      this.productCache.set(productId, p);
    }
    return p;
  }

  /**
   * "Add to cart" on a product card or a list: one goes into the cart at once.
   * A product with a single size (or none) gets that size; one with a choice
   * goes in without a size, and the cart and checkout ask for it.
   */
  addFromList(productId: string): Observable<QuickAddResult> {
    return forkJoin([this.productOf(productId), this.api.getProductVariants(Number(productId)).pipe(catchError(() => of([] as ApiVariant[])))]).pipe(
      switchMap(([p, variants]): Observable<QuickAddResult> => {
        this.variantsByProduct.update((all) => ({ ...all, [productId]: variants }));
        if (!p.isAvailable || (p.stockQuantity != null && p.stockQuantity <= 0)) return of('unavailable');
        if (isCoupleProduct(variants)) return of<QuickAddResult>('open-product');
        const choices = variants.filter((v) => !!v.size || !!v.optionLabel);
        if (choices.length <= 1) return this.addSize(p, variants[0] ?? null);
        return this.addSize(p, null);
      }),
      catchError(() => of<QuickAddResult>('failed')),
    );
  }

  /** The size picked in the cart (first time or a change): the line becomes that size, same quantity. */
  chooseSize(line: { productId: string; variantId: number | null; size: string; quantity: number }, variant: ApiVariant): Observable<QuickAddResult> {
    return this.productOf(line.productId).pipe(
      switchMap((p) => {
        this.remove(line.productId, line.variantId, line.size);
        // The new size may have fewer left: never more than it has.
        const stock = variant.stockQuantity;
        return this.addSize(p, variant, stock != null && stock > 0 ? Math.min(line.quantity, stock) : line.quantity);
      }),
      catchError(() => of<QuickAddResult>('failed')),
    );
  }

  private key(productId: string | number, variantId: number | null | undefined, partnerVariantId?: number | null): string {
    return String(productId) + '|' + (variantId ?? '') + (partnerVariantId != null ? '|' + partnerVariantId : '');
  }

  /** The server key of a cart line as the cart page knows it (product, size, and her size for a couple product). */
  private lineKey(productId: string, variantId: number | null, size: string): string {
    const line = this.store.cart().find((i) => i.productId === productId && i.variantId === variantId && i.size === size);
    return this.key(productId, variantId, line?.partnerVariantId ?? null);
  }

  /** Loads a signed-in customer's cart from the server; guests get an empty list. */
  refresh(): Observable<ApiCartItem[]> {
    const userId = this.auth.userId();
    if (!userId) return of([]);
    return this.api.getCart(userId).pipe(
      catchError(() => of([] as ApiCartItem[])),
      tap((items) => {
        this.store.loadApiCart(items);
        this.serverIds = new Map(items.map((i) => [this.key(i.productId, i.variantId, i.partnerVariantId), i.cartItemId]));
      }),
    );
  }

  /** True when this cart line already holds all there is to sell. */
  atStock(line: { quantity: number; stock?: number | null }): boolean {
    return line.stock != null && line.quantity >= line.stock;
  }

  increase(productId: string, variantId: number | null, size: string, current: number): void {
    const line = this.store.cart().find((i) => i.productId === productId && i.variantId === variantId && i.size === size);
    if (line && this.atStock(line)) return;
    const key = this.lineKey(productId, variantId, size);
    this.store.updateCartQuantity(productId, size, current + 1);
    this.onServer(productId, variantId, (userId, id) => this.api.incrementCartItem(userId, id), key);
  }

  decrease(productId: string, variantId: number | null, size: string, current: number): void {
    if (current <= 1) {
      this.remove(productId, variantId, size);
      return;
    }
    const key = this.lineKey(productId, variantId, size);
    this.store.updateCartQuantity(productId, size, current - 1);
    this.onServer(productId, variantId, (userId, id) => this.api.decrementCartItem(userId, id), key);
  }

  remove(productId: string, variantId: number | null, size: string): void {
    const key = this.lineKey(productId, variantId, size);
    this.store.removeFromCart(productId, size);
    this.onServer(productId, variantId, (userId, id) => this.api.removeCartItem(userId, id), key);
  }

  /** The sizes a product comes in (and their fits); empty when it has none. */
  sizesOf(p: ApiProduct): Observable<ApiVariant[]> {
    return this.api.getProductVariants(p.id).pipe(catchError(() => of([] as ApiVariant[])));
  }

  /** What one of this size costs, as the product page works it out. */
  priceFor(p: ApiProduct, variant: ApiVariant | null): number {
    const base = variant?.priceOverride != null ? ownPriceAfterSale(p, variant.priceOverride) : baseProductPrice(p.price, p.discountPrice);
    return effectiveUnitPrice(base, p.id, p.categoryId, this.discounts.discountsFor(p.categoryId), isDiscountExcluded(p));
  }

  /**
   * Adds one of a product from a suggestion. A product with a choice of sizes
   * can't be added blind: the caller is told to ask for the size, and then adds
   * it with {@link addSize}.
   */
  quickAdd(p: ApiProduct): Observable<QuickAddResult> {
    if (!p.isAvailable || (p.stockQuantity != null && p.stockQuantity <= 0)) return of('unavailable');
    return this.sizesOf(p).pipe(
      switchMap((variants): Observable<QuickAddResult> =>
        isCoupleProduct(variants) ? of<QuickAddResult>('open-product')
          : variants.length > 1 ? of('choose-size') : this.addSize(p, variants[0] ?? null)),
    );
  }

  /** Adds a product in the size given (null: no size, or not chosen yet). */
  addSize(p: ApiProduct, variant: ApiVariant | null, quantity = 1): Observable<QuickAddResult> {
    if (variant && variant.stockQuantity != null && variant.stockQuantity <= 0) return of('unavailable');
    return of(variant).pipe(
      switchMap((): Observable<QuickAddResult> => {
        const base = variant?.priceOverride != null ? ownPriceAfterSale(p, variant.priceOverride) : baseProductPrice(p.price, p.discountPrice);
        const unitPrice = effectiveUnitPrice(base, p.id, p.categoryId, this.discounts.discountsFor(p.categoryId), isDiscountExcluded(p));
        // The whole choice, as the product page words it: "Black / Long / Drop Shoulder / M".
        const size = variantLabel(variant);
        this.pixel.addToCart(p.id, p.name, unitPrice, quantity);

        const userId = this.auth.userId();
        if (!userId) {
          const added = this.store.addToCart(String(p.id), size, quantity, {
            variantId: variant?.id ?? null, unitPrice, name: variant ? `${p.name} — ${size}` : p.name, image: p.imageUrl,
            stock: variant?.stockQuantity ?? p.stockQuantity ?? null,
          });
          return of<QuickAddResult>(added ? 'added' : 'at-stock');
        }
        return this.api.addToCart(userId, {
          userId, productId: String(p.id), variantId: variant?.id ?? null, quantity, deliveryInstructions: null,
        }).pipe(
          tap((item) => {
            this.store.syncApiCartItem(item);
            this.serverIds.set(this.key(item.productId, item.variantId, item.partnerVariantId), item.cartItemId);
          }),
          map((): QuickAddResult => 'added'),
          catchError((err) => of<QuickAddResult>(isStockRefusal(err) ? 'at-stock' : 'failed')),
        );
      }),
    );
  }

  /** Runs a server change for a signed-in customer, looking the line id up first when needed. */
  private onServer(productId: string, variantId: number | null,
                   call: (userId: string, cartItemId: string) => Observable<unknown>, lineKey?: string): void {
    const userId = this.auth.userId();
    if (!userId) return;
    const known = this.serverIds.get(lineKey ?? this.key(productId, variantId));
    if (known) {
      call(userId, known).pipe(catchError(() => of(null))).subscribe();
      return;
    }
    // A line added since the cart was last loaded: ask the server for its id.
    this.api.getCart(userId).pipe(catchError(() => of([] as ApiCartItem[]))).subscribe((items) => {
      this.serverIds = new Map(items.map((i) => [this.key(i.productId, i.variantId), i.cartItemId]));
      const id = this.serverIds.get(this.key(productId, variantId));
      if (id) call(userId, id).pipe(catchError(() => of(null))).subscribe();
    });
  }
}

/** The server turned an add down because the last ones are already in the cart (or it sold out). */
export function isStockRefusal(err: unknown): boolean {
  const e = err as { status?: number; error?: { message?: string } };
  const message = e?.error?.message ?? '';
  return e?.status === 400 && (message.startsWith('Only ') || message.includes('sold out'));
}
