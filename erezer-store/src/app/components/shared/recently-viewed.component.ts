import { CurrencyPipe } from '@angular/common';
import { Component, computed, inject, input, OnInit, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { catchError, forkJoin, of } from 'rxjs';
import { ApiService } from '../../core/api.service';
import { ApiProduct } from '../../core/api.models';
import { RecentlyViewedService } from '../../core/recently-viewed.service';
import { DiscountsStore } from '../../core/store/discounts.store';
import { baseProductPrice } from '../../core/discount-pricing';

import { ListImageDirective } from '../../core/list-image.directive';
/**
 * Shows the customer's last few visited products. Renders nothing when the
 * list is empty (so it's safe to drop on any page). Pass the current product
 * id on the PDP to exclude it from the carousel.
 */
@Component({
  selector: 'app-recently-viewed',
  standalone: true,
  imports: [ListImageDirective, CurrencyPipe, RouterLink],
  template: `
    @if (products().length > 0) {
      <section>
        <div class="mb-5">
          <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">Recently viewed</p>
          <h2 class="app-section-title mt-2 text-2xl">{{ title() }}</h2>
        </div>
        <div class="grid grid-cols-2 gap-3 sm:gap-4 md:grid-cols-3 lg:grid-cols-6">
          @for (p of products(); track p.id) {
            <a [routerLink]="['/product', p.id]"
              class="group app-card overflow-hidden transition-all duration-300 hover:-translate-y-1 hover:shadow-xl hover:shadow-black/10 dark:hover:shadow-black/40">
              <!-- The whole picture, not a square cut from its middle. -->
              <div class="relative aspect-[4/5] overflow-hidden bg-neutral-100 dark:bg-neutral-900">
                <img [listImg]="p.imageUrl" alt="" aria-hidden="true" loading="lazy"
                  class="absolute inset-0 h-full w-full scale-125 object-cover opacity-70 blur-xl" />
                <img [listImg]="p.imageUrl" [alt]="p.name" data-testid="recent-image"
                  class="relative h-full w-full object-contain" />
              </div>
              <div class="p-3">
                <p class="truncate text-sm font-medium">{{ p.name }}</p>
                <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">{{ effectivePrice(p) | currency:'BDT':'৳' }}</p>
              </div>
            </a>
          }
        </div>
      </section>
    }
  `,
})
export class RecentlyViewedComponent implements OnInit {
  /** PDP excludes the product currently being viewed. */
  readonly excludeId = input<number | string | null>(null);
  readonly limit     = input<number>(6);
  readonly title     = input<string>('Recently viewed');

  private readonly recents = inject(RecentlyViewedService);
  private readonly api     = inject(ApiService);
  private readonly discounts = inject(DiscountsStore);

  protected readonly products = signal<ApiProduct[]>([]);

  /** Effective price (sale + automatic discount), consistent with cards/PDP. */
  protected effectivePrice(p: ApiProduct): number {
    return this.discounts.effectivePrice(
      baseProductPrice(p.price, p.discountPrice), p.id, p.categoryId,
      this.discounts.isExcluded(p));
  }

  /** Recompute the id list (excluding the current PDP) whenever inputs change. */
  protected readonly idsToFetch = computed(() =>
    this.recents.others(this.excludeId(), this.limit())
  );

  ngOnInit(): void {
    const ids = this.idsToFetch();
    if (ids.length === 0) {
      this.products.set([]);
      return;
    }
    // Fetch in parallel; tolerate per-product failures (the product may have
    // been deleted since the user viewed it).
    forkJoin(ids.map((id) =>
      this.api.getProductById(id).pipe(catchError(() => of(null))),
    )).subscribe((results) => {
      const ordered: ApiProduct[] = [];
      for (let i = 0; i < ids.length; i++) {
        const product = results[i];
        if (product) ordered.push(product);
      }
      this.products.set(ordered);
    });
  }
}
