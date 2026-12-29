import { CurrencyPipe, DatePipe } from '@angular/common';
import { Component, computed, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { catchError, of } from 'rxjs';
import { ApiService } from '../core/api.service';
import {
  ApiActiveDiscount,
  ApiProduct,
  ApiProductImage,
  ApiProductOption,
  ApiRatingSummary,
  ApiReview,
  ApiStockStatus,
  ApiStoreSettings,
  ApiSizeChartEntry, ApiSizeFinder, ApiSizeFinderRule,
  ApiVariant,
} from '../core/api.models';
import { EcommerceStore } from '../core/store/ecommerce.store';
import { DiscountsStore } from '../core/store/discounts.store';
import { AuthService } from '../core/auth.service';
import { ProductCardComponent } from '../components/shared/product-card.component';
import { RecentlyViewedComponent } from '../components/shared/recently-viewed.component';
import { RecentlyViewedService } from '../core/recently-viewed.service';
import { baseProductPrice, effectiveUnitPrice, isDiscountExcluded, ownPriceAfterSale } from '../core/discount-pricing';
import { PixelService } from '../core/pixel.service';
import { SeoService } from '../core/seo.service';
import { RevealDirective } from '../core/reveal.directive';

import { ListImageDirective } from '../core/list-image.directive';
@Component({
  standalone: true,
  imports: [ListImageDirective, CurrencyPipe, DatePipe, FormsModule, RouterLink, ProductCardComponent, RecentlyViewedComponent, RevealDirective],
  template: `
    @if (loading()) {
      <!-- Skeleton -->
      <div class="grid gap-10 lg:grid-cols-2">
        <div class="aspect-[3/4] w-full animate-pulse rounded-2xl bg-neutral-200 dark:bg-neutral-800"></div>
        <div class="space-y-4 pt-4">
          <div class="h-3 w-24 animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
          <div class="h-8 w-2/3 animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
          <div class="h-5 w-32 animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
          <div class="h-24 w-full animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
          <div class="h-12 w-full animate-pulse rounded-full bg-neutral-200 dark:bg-neutral-800"></div>
        </div>
      </div>
    } @else if (product(); as p) {
      <div class="space-y-16 lg:pb-0">

        <!-- ── Breadcrumb ────────────────────────────────────────────────── -->
        <nav class="flex items-center gap-1.5 text-xs text-neutral-500 dark:text-neutral-400">
          <a routerLink="/" class="transition hover:text-neutral-900 dark:hover:text-neutral-100">Home</a>
          <span class="text-neutral-300 dark:text-neutral-600">/</span>
          <a routerLink="/shop" class="transition hover:text-neutral-900 dark:hover:text-neutral-100">Shop</a>
          <span class="text-neutral-300 dark:text-neutral-600">/</span>
          <span class="truncate text-neutral-700 dark:text-neutral-300">{{ p.name }}</span>
        </nav>

        <!-- ── Product hero ──────────────────────────────────────────────── -->
        <div class="grid gap-8 lg:grid-cols-2 lg:gap-12">

          <!-- Gallery -->
          <div class="flex flex-col gap-3 lg:flex-row-reverse lg:items-start">
            <!-- Main image: the whole picture at its own shape. The frame takes
                 the picture's height rather than a fixed 3:4, which cut the
                 sides or the top off anything that wasn't 3:4. A very tall
                 picture is held to the screen's height and shown whole inside it. -->
            <div class="group relative min-w-0 flex-1 overflow-hidden rounded-3xl bg-neutral-100 dark:bg-neutral-900" data-testid="pdp-image-frame">
              @for (url of [activeImageUrl(p)]; track url) {
                <img [src]="url" [alt]="p.name" data-testid="pdp-image"
                  class="fade-img block h-auto max-h-[calc(100vh-7rem)] min-h-[12rem] w-full object-contain" />
              }

              <!-- badges -->
              <div class="absolute left-4 top-4 flex flex-col gap-2">
                @if (hasAutoDiscount(p) || p.discountPrice < p.price) {
                  <span class="rounded-full bg-neutral-900 px-3 py-1 text-[11px] font-semibold uppercase tracking-wider text-white dark:bg-white dark:text-black">Sale</span>
                }
                @if (effectiveStockStatus() === 'OUT_OF_STOCK') {
                  <span class="rounded-full bg-red-600 px-3 py-1 text-[11px] font-semibold uppercase tracking-wider text-white">Sold out</span>
                }
              </div>

              <!-- arrows -->
              @if (images().length > 1) {
                <button type="button" (click)="prevImage()" aria-label="Previous image"
                  class="absolute left-3 top-1/2 inline-flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-white/80 text-neutral-900 opacity-0 shadow-md backdrop-blur transition group-hover:opacity-100 hover:scale-110 dark:bg-neutral-900/80 dark:text-white">
                  <svg class="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path stroke-linecap="round" stroke-linejoin="round" d="M15 19l-7-7 7-7"/></svg>
                </button>
                <button type="button" (click)="nextImage()" aria-label="Next image"
                  class="absolute right-3 top-1/2 inline-flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-white/80 text-neutral-900 opacity-0 shadow-md backdrop-blur transition group-hover:opacity-100 hover:scale-110 dark:bg-neutral-900/80 dark:text-white">
                  <svg class="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path stroke-linecap="round" stroke-linejoin="round" d="M9 5l7 7-7 7"/></svg>
                </button>
                <span class="absolute bottom-4 left-1/2 -translate-x-1/2 rounded-full bg-black/50 px-2.5 py-1 text-[11px] font-medium text-white backdrop-blur">
                  {{ currentImageIndex() + 1 }} / {{ images().length }}
                </span>
              }

              <!-- wishlist -->
              <button type="button" (click)="store.toggleWishlist(toStr(p.id), { name: p.name, price: effectivePrice(p) })"
                [attr.aria-label]="store.isWishlisted(toStr(p.id)) ? 'Remove from wishlist' : 'Add to wishlist'"
                class="absolute right-4 top-4 inline-flex h-10 w-10 items-center justify-center rounded-full bg-white/85 text-neutral-900 shadow-sm backdrop-blur transition hover:scale-110 dark:bg-neutral-900/80 dark:text-white">
                <svg class="h-5 w-5" viewBox="0 0 24 24" [attr.fill]="store.isWishlisted(toStr(p.id)) ? '#f43f5e' : 'none'"
                  [attr.stroke]="store.isWishlisted(toStr(p.id)) ? '#f43f5e' : 'currentColor'" stroke-width="1.6">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M21 8.25c0-2.485-2.099-4.5-4.688-4.5-1.935 0-3.597 1.126-4.312 2.733-.715-1.607-2.377-2.733-4.313-2.733C5.1 3.75 3 5.765 3 8.25c0 7.22 9 12 9 12s9-4.78 9-12z" />
                </svg>
              </button>
            </div>

            <!-- Thumbnails -->
            @if (images().length > 1) {
              <div class="no-scrollbar flex gap-2.5 overflow-x-auto lg:w-20 lg:flex-col lg:overflow-y-auto">
                @for (img of images(); track img.id) {
                  <button type="button" (click)="selectedImageId.set(img.id)"
                    class="aspect-[3/4] h-20 flex-shrink-0 overflow-hidden rounded-xl border-2 transition lg:h-auto lg:w-full"
                    [class.border-neutral-900]="selectedImageId() === img.id"
                    [class.dark:border-white]="selectedImageId() === img.id"
                    [class.border-transparent]="selectedImageId() !== img.id"
                    [class.opacity-60]="selectedImageId() !== img.id">
                    <img [listImg]="img.url" [alt]="img.altText ?? p.name" class="h-full w-full object-cover" />
                  </button>
                }
              </div>
            }
          </div>

          <!-- Info column (sticky on desktop) -->
          <div class="lg:sticky lg:top-24 lg:self-start">
            <!-- Tighter on a phone, where every gap is a third of the screen's
                 width away from the next thing to read. -->
            <div class="space-y-4 sm:space-y-6">

              <!-- title block -->
              <div class="space-y-2 sm:space-y-3">
                @if (p.brand) {
                  <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">{{ p.brand }}</p>
                }
                <h1 class="text-3xl font-semibold tracking-tight md:text-4xl">{{ p.name }}</h1>
                @if (p.productCode) {
                  <p class="text-xs tracking-wide text-neutral-500 dark:text-neutral-400" data-testid="product-code">Product code: {{ p.productCode }}</p>
                }

                <!-- rating -->
                @if (ratingSummary(); as rs) {
                  <button type="button" (click)="scrollTo('reviews')" class="group flex items-center gap-2">
                    <span class="flex text-amber-400">
                      @for (star of [1,2,3,4,5]; track star) {
                        <span class="text-lg">{{ star <= rs.avgRating ? '★' : (star - 0.5 <= rs.avgRating ? '⯨' : '☆') }}</span>
                      }
                    </span>
                    <span class="text-sm font-medium">{{ rs.avgRating.toFixed(1) }}</span>
                    <span class="text-sm text-neutral-500 underline-offset-4 group-hover:underline dark:text-neutral-400">({{ rs.totalReviews }} reviews)</span>
                  </button>
                } @else {
                  <div class="flex items-center gap-2 text-neutral-300">
                    <span class="flex text-lg">★★★★★</span>
                    <span class="text-sm text-neutral-500 dark:text-neutral-400">No ratings yet</span>
                  </div>
                }
              </div>

              <!-- price -->
              <div class="flex flex-wrap items-baseline gap-3">
                <p class="text-2xl font-semibold tracking-tight">{{ effectivePrice(p) | currency:'BDT':'৳' }}</p>
                @if (hasAutoDiscount(p)) {
                  <p class="text-base text-neutral-400 line-through">{{ basePrice(p) | currency:'BDT':'৳' }}</p>
                  <span class="rounded-full bg-emerald-100 px-2.5 py-0.5 text-xs font-semibold text-emerald-700 dark:bg-emerald-900/60 dark:text-emerald-300">
                    Save {{ (basePrice(p) - effectivePrice(p)) | currency:'BDT':'৳' }}
                  </span>
                } @else if (regularPrice(p) > basePrice(p)) {
                  <p class="text-base text-neutral-400 line-through" data-testid="pdp-regular-price">{{ regularPrice(p) | currency:'BDT':'৳' }}</p>
                }
              </div>

              <!-- What delivery costs, when the shop has said so for this product. -->
              @if (deliveryNote(p); as delivery) {
                <p class="flex items-center gap-1.5 text-sm font-medium"
                  [class.text-emerald-700]="delivery.free"
                  [class.dark:text-emerald-400]="delivery.free"
                  [class.text-neutral-600]="!delivery.free"
                  [class.dark:text-neutral-300]="!delivery.free">
                  <svg class="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" d="M3 7h11v8H3V7zm11 3h4l3 3v2h-7v-5zM7 19a1.5 1.5 0 100-3 1.5 1.5 0 000 3zm10 0a1.5 1.5 0 100-3 1.5 1.5 0 000 3z"/>
                  </svg>
                  {{ delivery.label }}
                </p>
              }
              @if (paymentNote(p); as payNote) {
                <p class="flex items-center gap-1.5 text-sm font-medium text-neutral-600 dark:text-neutral-300" data-testid="payment-note">
                  <svg class="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" d="M2.25 8.25h19.5M2.25 9h19.5m-16.5 5.25h6m-6 2.25h3m-3.75 3h15a2.25 2.25 0 002.25-2.25V6.75A2.25 2.25 0 0019.5 4.5h-15a2.25 2.25 0 00-2.25 2.25v10.5A2.25 2.25 0 004.5 19.5z"/>
                  </svg>
                  {{ payNote }}
                </p>
              }

              <div class="border-t border-neutral-200 dark:border-neutral-800"></div>

              <!-- The product's own options: colour as swatches, anything else as buttons.
                   One of each is always chosen; a choice with nothing in stock is greyed. -->
              @for (option of shownOptions(); track option.id) {
                <div class="space-y-3" data-testid="option-picker" [attr.data-option]="option.name">
                  <p class="text-sm font-medium">
                    {{ option.name }}<span class="ml-1 text-neutral-500 dark:text-neutral-400">· {{ choiceName(option) }}</span>
                  </p>
                  <div class="flex flex-wrap gap-2">
                    @for (value of option.values; track value.id) {
                      @if (option.kind === 'COLOUR') {
                        <button type="button" (click)="selectChoice(option.id, value.id)" [title]="value.value"
                          [attr.aria-label]="value.value" [attr.aria-pressed]="selectedChoices()[option.id] === value.id"
                          data-testid="option-value"
                          class="relative h-10 w-10 rounded-full border-2 p-0.5 transition"
                          [class.border-neutral-900]="selectedChoices()[option.id] === value.id"
                          [class.dark:border-white]="selectedChoices()[option.id] === value.id"
                          [class.border-transparent]="selectedChoices()[option.id] !== value.id"
                          [class.opacity-40]="!isChoiceAvailable(option.id, value.id)">
                          <span class="block h-full w-full rounded-full border border-neutral-300 dark:border-neutral-600" [style.background]="value.hex || '#e5e5e5'"></span>
                          @if (!isChoiceAvailable(option.id, value.id)) {
                            <span class="pointer-events-none absolute inset-0 flex items-center justify-center" aria-hidden="true">
                              <span class="block h-px w-8 rotate-45 bg-neutral-500"></span>
                            </span>
                          }
                        </button>
                      } @else {
                        <button type="button" (click)="selectChoice(option.id, value.id)"
                          [attr.aria-pressed]="selectedChoices()[option.id] === value.id" data-testid="option-value"
                          class="min-h-11 rounded-xl border px-4 py-2 text-sm font-medium transition"
                          [class.border-neutral-900]="selectedChoices()[option.id] === value.id"
                          [class.bg-neutral-900]="selectedChoices()[option.id] === value.id"
                          [class.text-white]="selectedChoices()[option.id] === value.id"
                          [class.dark:border-white]="selectedChoices()[option.id] === value.id"
                          [class.dark:bg-white]="selectedChoices()[option.id] === value.id"
                          [class.dark:text-black]="selectedChoices()[option.id] === value.id"
                          [class.border-neutral-200]="selectedChoices()[option.id] !== value.id"
                          [class.dark:border-neutral-700]="selectedChoices()[option.id] !== value.id"
                          [class.opacity-40]="!isChoiceAvailable(option.id, value.id)"
                          [class.line-through]="!isChoiceAvailable(option.id, value.id)">{{ value.value }}</button>
                      }
                    }
                  </div>
                </div>
              }

              <!-- fit picker: Drop Shoulder or Regular Fit, when the product comes in fits.
                   Each fit has its own sizes, stock and price, so it is chosen first. -->
              @if (availableFits().length > 0) {
                <div class="space-y-3" data-testid="fit-picker">
                  <p class="text-sm font-medium">
                    Fit<span class="ml-1 text-neutral-500 dark:text-neutral-400">· {{ fitLabelOf(selectedFit()) }}</span>
                  </p>
                  <div class="flex flex-wrap gap-2">
                    @for (f of availableFits(); track f) {
                      <button type="button" (click)="selectFit(f)" [attr.aria-pressed]="selectedFit() === f"
                        [attr.data-testid]="'fit-' + f"
                        class="rounded-xl border px-5 py-2.5 text-sm font-medium transition"
                        [class.border-neutral-900]="selectedFit() === f"
                        [class.bg-neutral-900]="selectedFit() === f"
                        [class.text-white]="selectedFit() === f"
                        [class.dark:border-white]="selectedFit() === f"
                        [class.dark:bg-white]="selectedFit() === f"
                        [class.dark:text-black]="selectedFit() === f"
                        [class.border-neutral-200]="selectedFit() !== f"
                        [class.dark:border-neutral-700]="selectedFit() !== f"
                        [class.hover:border-neutral-400]="selectedFit() !== f">{{ fitLabelOf(f) }}</button>
                    }
                  </div>
                </div>
              }

              <!-- size picker -->
              @if (availableSizes().length > 0 || customEnabled()) {
                <div class="space-y-3">
                  <div class="flex items-center justify-between">
                    <p class="text-sm font-medium">
                      {{ isCouple() ? 'His size' : 'Size' }}<span class="ml-1 text-neutral-500 dark:text-neutral-400">{{ selectedSize() ? '· ' + selectedSize() : (customSelected() ? '· Custom' : '') }}</span>
                    </p>
                    @if (sizeChart() && sizeChart()!.rows.length > 0) {
                      <button type="button" (click)="openSizeGuide()" class="inline-flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wide text-neutral-500 underline underline-offset-4 hover:text-neutral-900 dark:hover:text-neutral-100">
                        <svg xmlns="http://www.w3.org/2000/svg" class="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.6"><path stroke-linecap="round" stroke-linejoin="round" d="M3 7.5h18M3 12h18M3 16.5h18M7.5 4.5v3m4.5-3v6m4.5-6v3"/></svg>
                        Size chart &amp; fit
                      </button>
                    }
                  </div>
                  <div class="flex flex-wrap gap-2">
                    @for (s of availableSizes(); track s) {
                      <button type="button" (click)="selectSize(s)" [disabled]="!isSizeAvailable(s)"
                        class="min-w-12 rounded-xl border px-4 py-2.5 text-sm font-medium transition"
                        [class.border-neutral-900]="selectedSize() === s"
                        [class.bg-neutral-900]="selectedSize() === s"
                        [class.text-white]="selectedSize() === s"
                        [class.dark:border-white]="selectedSize() === s"
                        [class.dark:bg-white]="selectedSize() === s"
                        [class.dark:text-black]="selectedSize() === s"
                        [class.border-neutral-200]="selectedSize() !== s"
                        [class.dark:border-neutral-700]="selectedSize() !== s"
                        [class.hover:border-neutral-400]="selectedSize() !== s && isSizeAvailable(s)"
                        [class.opacity-40]="!isSizeAvailable(s)"
                        [class.line-through]="!isSizeAvailable(s)">{{ s }}</button>
                    }
                    @if (customEnabled()) {
                      <button type="button" (click)="selectCustom()"
                        class="min-w-12 rounded-full border px-5 py-2.5 text-sm font-semibold transition"
                        [class.border-neutral-900]="customSelected()"
                        [class.bg-neutral-900]="customSelected()"
                        [class.text-white]="customSelected()"
                        [class.dark:border-white]="customSelected()"
                        [class.dark:bg-white]="customSelected()"
                        [class.dark:text-black]="customSelected()"
                        [class.border-neutral-300]="!customSelected()"
                        [class.dark:border-neutral-700]="!customSelected()"
                        [class.hover:border-neutral-400]="!customSelected()">Custom</button>
                    }
                  </div>

                  <!-- couple product: her size, in the same fit and colour as his -->
                  @if (isCouple()) {
                    <div class="space-y-3 pt-1" data-testid="her-size-picker">
                      <p class="text-sm font-medium">
                        Her size<span class="ml-1 text-neutral-500 dark:text-neutral-400">{{ herSize() ? '· ' + herSize() : '' }}</span>
                      </p>
                      <div class="flex flex-wrap gap-2">
                        @for (s of herSizes(); track s) {
                          <button type="button" (click)="selectHerSize(s)" [disabled]="!isHerSizeAvailable(s)"
                            [attr.data-testid]="'her-size-' + s"
                            class="min-w-12 rounded-xl border px-4 py-2.5 text-sm font-medium transition"
                            [class.border-neutral-900]="herSize() === s"
                            [class.bg-neutral-900]="herSize() === s"
                            [class.text-white]="herSize() === s"
                            [class.dark:border-white]="herSize() === s"
                            [class.dark:bg-white]="herSize() === s"
                            [class.dark:text-black]="herSize() === s"
                            [class.border-neutral-200]="herSize() !== s"
                            [class.dark:border-neutral-700]="herSize() !== s"
                            [class.hover:border-neutral-400]="herSize() !== s && isHerSizeAvailable(s)"
                            [class.opacity-40]="!isHerSizeAvailable(s)"
                            [class.line-through]="!isHerSizeAvailable(s)">{{ s }}</button>
                        } @empty {
                          <p class="text-sm text-neutral-500">Her piece isn't available in this fit or colour right now.</p>
                        }
                      </div>
                    </div>
                  }

                  <!-- custom measurements panel -->
                  @if (customSelected()) {
                    <div class="rounded-2xl border border-neutral-200 bg-neutral-50 p-4 dark:border-neutral-800 dark:bg-neutral-900/50">
                      <p class="text-sm font-bold uppercase tracking-wide">
                        {{ customNoteText() }}
                        @if (customSurchargeAmt() > 0) { <span class="text-neutral-500">(+{{ customSurchargeAmt() }} BDT)</span> }
                      </p>
                      <div class="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-2">
                        @for (col of customColumns(); track col) {
                          <label class="text-xs font-semibold uppercase tracking-wide text-neutral-500">
                            {{ col }} (in)
                            <input type="number" min="0" step="0.5" inputmode="decimal"
                              [ngModel]="customValues()[col] || ''" (ngModelChange)="setCustomValue(col, $event)"
                              [ngModelOptions]="{ standalone: true }"
                              placeholder="e.g. 38"
                              class="mt-1 w-full rounded-xl border bg-white px-3 py-2.5 text-sm outline-none transition focus:border-neutral-500 dark:bg-neutral-900"
                              [class.border-red-400]="!(customValues()[col] && customValues()[col].trim())"
                              [class.border-neutral-200]="customValues()[col] && customValues()[col].trim()"
                              [class.dark:border-neutral-700]="customValues()[col] && customValues()[col].trim()" />
                          </label>
                        }
                      </div>
                      <label class="mt-3 block text-xs font-semibold uppercase tracking-wide text-neutral-500">
                        Special instructions / comments
                        <textarea rows="3" [ngModel]="customComments()" (ngModelChange)="customComments.set($event)"
                          [ngModelOptions]="{ standalone: true }"
                          placeholder="e.g. customized sleeve length, fit preferences..."
                          class="mt-1 w-full rounded-xl border border-neutral-200 bg-white px-3 py-2.5 text-sm outline-none transition focus:border-neutral-500 dark:border-neutral-700 dark:bg-neutral-900"></textarea>
                      </label>
                    </div>
                  }
                </div>
              }

              <!-- stock -->
              @if (effectiveStockStatus(); as status) {
                <span class="inline-flex items-center gap-2 text-sm font-medium"
                  [class.text-emerald-600]="status === 'IN_STOCK'"
                  [class.text-amber-600]="status === 'LOW_STOCK'"
                  [class.text-red-600]="status === 'OUT_OF_STOCK'">
                  <span class="relative flex h-2 w-2">
                    <span class="absolute inline-flex h-full w-full rounded-full opacity-60"
                      [class.bg-emerald-500]="status === 'IN_STOCK'" [class.animate-ping]="status === 'IN_STOCK'"
                      [class.bg-amber-500]="status === 'LOW_STOCK'"
                      [class.bg-red-500]="status === 'OUT_OF_STOCK'"></span>
                    <span class="relative inline-flex h-2 w-2 rounded-full"
                      [class.bg-emerald-500]="status === 'IN_STOCK'"
                      [class.bg-amber-500]="status === 'LOW_STOCK'"
                      [class.bg-red-500]="status === 'OUT_OF_STOCK'"></span>
                  </span>
                  {{ stockText(status) }}
                </span>
              }

              <!-- quantity + actions -->
              <div class="flex flex-wrap items-center gap-3">
                <div class="inline-flex items-center rounded-full border border-neutral-300 dark:border-neutral-700">
                  <button type="button" (click)="decreaseQty()" aria-label="Decrease quantity"
                    class="flex h-11 w-11 items-center justify-center text-lg transition hover:bg-neutral-100 rounded-l-full dark:hover:bg-neutral-800">−</button>
                  <span class="min-w-10 text-center text-sm font-medium tabular-nums">{{ quantity() }}</span>
                  <button type="button" (click)="increaseQty()" aria-label="Increase quantity"
                    class="flex h-11 w-11 items-center justify-center text-lg transition hover:bg-neutral-100 rounded-r-full dark:hover:bg-neutral-800">+</button>
                </div>
                <button class="btn-primary h-11 flex-1 !rounded-full" [disabled]="!canAddToCart()" (click)="addToCart(p)">
                  {{ addToCartLabel() }}
                </button>
              </div>

              @if (cartMessage()) {
                <p class="text-sm" [class.text-emerald-600]="!cartMessageError()" [class.text-red-600]="cartMessageError()">{{ cartMessage() }}</p>
              }

              <!-- The description comes after the choices and the Add to cart button, so
                   a long one never pushes the button down the page.
                   pre-line: a description typed as a list keeps its lines. -->
              @if (p.description) {
                <p class="whitespace-pre-line border-t border-neutral-200 pt-5 leading-relaxed text-neutral-600 dark:border-neutral-800 dark:text-neutral-300" data-testid="pdp-description">{{ p.description }}</p>
              }

              <!-- trust row -->
              <div class="grid grid-cols-3 gap-3 border-t border-neutral-200 pt-5 dark:border-neutral-800">
                @for (t of trust; track t.title) {
                  <div class="flex flex-col items-center gap-1.5 text-center">
                    <span class="text-neutral-700 dark:text-neutral-300">
                      @switch (t.icon) {
                        @case ('truck') { <svg class="h-6 w-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5"><path stroke-linecap="round" stroke-linejoin="round" d="M8.25 18.75a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 00-3 0m3 0h6m-9 0H3.375a1.125 1.125 0 01-1.125-1.125V14.25m17.25 4.5a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 00-3 0m3 0h1.125c.621 0 1.129-.504 1.09-1.124a17.902 17.902 0 00-3.213-9.193 2.056 2.056 0 00-1.66-.84H14.25M16.5 18.75h-6V5.25A1.125 1.125 0 009.375 4.125H4.5"/></svg> }
                        @case ('refresh') { <svg class="h-6 w-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5"><path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992V4.356M3.985 19.644v-4.992h4.992m-9.336-2.298A8.25 8.25 0 016.34 4.34m-2.32 8.32A8.25 8.25 0 0017.66 19.66M19.98 11.34A8.25 8.25 0 006.34 4.34"/></svg> }
                        @default { <svg class="h-6 w-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5"><path stroke-linecap="round" stroke-linejoin="round" d="M9 12.75L11.25 15 15 9.75M21 12c0 5.25-3.6 8.25-8.4 9.6a1.2 1.2 0 01-.6 0C7.2 20.25 3.6 17.25 3.6 12V6.3a1.2 1.2 0 01.75-1.11l7.2-2.7a1.2 1.2 0 01.9 0l7.2 2.7A1.2 1.2 0 0121 6.3z"/></svg> }
                      }
                    </span>
                    <p class="text-xs font-semibold leading-tight">{{ t.title }}</p>
                    <p class="text-[11px] leading-tight app-muted">{{ t.sub }}</p>
                  </div>
                }
              </div>

              <!-- accordions -->
              <div id="product-details" class="border-t border-neutral-200 dark:border-neutral-800">

                @if (p.material || p.careInstructions) {
                  <div class="border-b border-neutral-200 dark:border-neutral-800">
                    <button type="button" (click)="toggleSection('details')" class="acc-trigger">
                      Details &amp; care
                      <svg class="acc-chevron" [class.rotate-180]="openSection() === 'details'" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path stroke-linecap="round" stroke-linejoin="round" d="M19 9l-7 7-7-7"/></svg>
                    </button>
                    @if (openSection() === 'details') {
                      <div class="acc-panel space-y-2 text-sm text-neutral-600 dark:text-neutral-300">
                        @if (p.material) { <p><span class="text-neutral-500">Material:</span> {{ p.material }}</p> }
                        @if (p.careInstructions) { <p class="whitespace-pre-line">{{ p.careInstructions }}</p> }
                      </div>
                    }
                  </div>
                }

                @if (settings(); as s) {
                  @if (s.returnPolicyText) {
                    <div class="border-b border-neutral-200 dark:border-neutral-800">
                      <button type="button" (click)="toggleSection('returns')" class="acc-trigger">
                        Returns &amp; exchanges
                        <svg class="acc-chevron" [class.rotate-180]="openSection() === 'returns'" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path stroke-linecap="round" stroke-linejoin="round" d="M19 9l-7 7-7-7"/></svg>
                      </button>
                      @if (openSection() === 'returns') {
                        <div class="acc-panel text-sm text-neutral-600 dark:text-neutral-300">
                          <p class="whitespace-pre-line">{{ s.returnPolicyText }}</p>
                          <p class="mt-3">
                            Need help? Call
                            @if (s.supportPhone) { <a class="underline underline-offset-2" [href]="'tel:' + s.supportPhone">{{ s.supportPhone }}</a> }
                            @if (s.supportEmail) { or email <a class="underline underline-offset-2" [href]="'mailto:' + s.supportEmail">{{ s.supportEmail }}</a> }@if (s.supportHours) { <span class="text-neutral-400"> · {{ s.supportHours }}</span> }.
                          </p>
                        </div>
                      }
                    </div>
                  }

                  @if (sizeChart(); as chart) { @if (chart.rows.length > 0) {
                    <div class="border-b border-neutral-200 dark:border-neutral-800">
                      <button type="button" (click)="toggleSection('sizechart')" class="acc-trigger">
                        <span data-testid="size-chart-title">Size chart@if (sizeChartFit(); as fit) { <span class="font-normal text-neutral-500 dark:text-neutral-400">· {{ fit }}</span> }</span>
                        <svg class="acc-chevron" [class.rotate-180]="openSection() === 'sizechart'" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path stroke-linecap="round" stroke-linejoin="round" d="M19 9l-7 7-7-7"/></svg>
                      </button>
                      @if (openSection() === 'sizechart') {
                        <div class="acc-panel">
                          <div class="mb-3 inline-flex rounded-full border border-neutral-200 p-0.5 dark:border-neutral-700">
                            <button type="button" (click)="sizeUnit.set('cm')" class="rounded-full px-3 py-1 text-xs font-medium transition"
                              [class.bg-neutral-900]="sizeUnit() === 'cm'" [class.text-white]="sizeUnit() === 'cm'"
                              [class.dark:bg-white]="sizeUnit() === 'cm'" [class.dark:text-black]="sizeUnit() === 'cm'">cm</button>
                            <button type="button" (click)="sizeUnit.set('inch')" class="rounded-full px-3 py-1 text-xs font-medium transition"
                              [class.bg-neutral-900]="sizeUnit() === 'inch'" [class.text-white]="sizeUnit() === 'inch'"
                              [class.dark:bg-white]="sizeUnit() === 'inch'" [class.dark:text-black]="sizeUnit() === 'inch'">inch</button>
                          </div>
                          <div class="overflow-x-auto">
                            <table class="w-full border-collapse text-sm">
                              <thead>
                                <tr class="border-b border-neutral-200 text-left text-neutral-500 dark:border-neutral-700">
                                  <th class="py-2 pr-4 font-medium">Size</th>
                                  @for (col of chart.columns; track $index) { <th class="py-2 pr-4 font-medium">{{ col }}</th> }
                                </tr>
                              </thead>
                              <tbody>
                                @for (row of chart.rows; track $index) {
                                  <tr class="border-b border-neutral-100 dark:border-neutral-800">
                                    <td class="py-2 pr-4 font-semibold">{{ row.size }}</td>
                                    @for (cell of row.cells; track $index) {
                                      <td class="py-2 pr-4 text-neutral-600 dark:text-neutral-300">{{ (sizeUnit() === 'cm' ? cell.cm : cell.inch) ?? '—' }}</td>
                                    }
                                  </tr>
                                }
                              </tbody>
                            </table>
                          </div>
                        </div>
                      }
                    </div>
                  } }
                }
              </div>
            </div>
          </div>
        </div>

        <!-- ── Related products ──────────────────────────────────────────── -->
        @if (related().length > 0) {
          <section>
            <div class="mb-6 flex items-end justify-between" appReveal>
              <div>
                <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">More to explore</p>
                <h2 class="app-section-title mt-2 text-2xl">You may also like</h2>
              </div>
              <a routerLink="/shop" class="text-sm font-medium underline underline-offset-4">Browse all</a>
            </div>
            <div class="grid grid-cols-2 gap-3 sm:gap-6 lg:grid-cols-4">
              @for (rel of related(); track rel.id; let i = $index) {
                <app-product-card [product]="store.toStoreProduct(rel)" [appReveal]="i" />
              }
            </div>
          </section>
        }

        <!-- ── Recently viewed ───────────────────────────────────────────── -->
        <app-recently-viewed [excludeId]="p.id" [limit]="6" />

        <!-- ── Reviews ───────────────────────────────────────────────────── -->
        <section id="reviews" class="scroll-mt-24">
          <div class="mb-6" appReveal>
            <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">Reviews</p>
            <h2 class="app-section-title mt-2 text-2xl">Customer reviews</h2>
          </div>

          <div class="grid gap-6 lg:grid-cols-[1fr_1.6fr] lg:items-start">

            <!-- Left: rating summary + write a review -->
            <div class="space-y-6 lg:sticky lg:top-24">

              <!-- Rating summary -->
              <article class="app-card p-6">
                @if (ratingSummary() && ratingSummary()!.totalReviews > 0) {
                  <div class="flex items-center gap-6">
                    <div class="text-center">
                      <p class="text-5xl font-semibold leading-none tracking-tight">{{ ratingSummary()!.avgRating.toFixed(1) }}</p>
                      <div class="mt-2 flex justify-center text-amber-400">
                        @for (star of [1,2,3,4,5]; track star) {
                          <span class="text-base">{{ star <= ratingSummary()!.avgRating ? '★' : (star - 0.5 <= ratingSummary()!.avgRating ? '⯨' : '☆') }}</span>
                        }
                      </div>
                    </div>
                    <div class="h-14 w-px bg-neutral-200 dark:bg-neutral-800"></div>
                    <div>
                      <p class="text-sm font-medium">Based on {{ ratingSummary()!.totalReviews }} review{{ ratingSummary()!.totalReviews === 1 ? '' : 's' }}</p>
                      <p class="mt-0.5 text-xs app-muted">Ratings from verified shoppers</p>
                    </div>
                  </div>
                } @else {
                  <div class="flex flex-col items-center gap-2 py-2 text-center">
                    <div class="flex text-lg text-neutral-300 dark:text-neutral-600">★★★★★</div>
                    <p class="text-sm font-medium">No reviews yet</p>
                    <p class="text-xs app-muted">Be the first to share your thoughts on this piece.</p>
                  </div>
                }
              </article>

              <!-- Write a review -->
              <article class="app-card p-6">
                <h3 class="text-base font-semibold">{{ editingReviewId() ? 'Edit your review' : 'Write a review' }}</h3>

                @if (!auth.isAuthenticated()) {
                  <div class="mt-4 flex flex-col items-center gap-3 rounded-2xl border border-dashed border-neutral-300 px-5 py-8 text-center dark:border-neutral-700">
                    <span class="inline-flex h-12 w-12 items-center justify-center rounded-full bg-neutral-100 text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400">
                      <svg class="h-6 w-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5"><path stroke-linecap="round" stroke-linejoin="round" d="M16.862 4.487l1.687-1.688a1.875 1.875 0 112.652 2.652L10.582 16.07a4.5 4.5 0 01-1.897 1.13L6 18l.8-2.685a4.5 4.5 0 011.13-1.897l8.932-8.931z"/></svg>
                    </span>
                    <div>
                      <p class="font-medium">Share your experience</p>
                      <p class="mt-1 text-sm app-muted">Sign in to write a review for this product.</p>
                    </div>
                    <a routerLink="/account" class="btn-primary">Sign in to review</a>
                  </div>
                } @else {
                  <div class="mt-4 space-y-4">
                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-neutral-500 dark:text-neutral-400">Your rating</span>
                      <div class="flex gap-1">
                        @for (star of [1,2,3,4,5]; track star) {
                          <button type="button" (click)="reviewRating.set(star)" class="text-3xl leading-none transition hover:scale-110"
                            [class.text-amber-400]="star <= reviewRating()" [class.text-neutral-300]="star > reviewRating()"
                            [class.dark:text-neutral-600]="star > reviewRating()"
                            [attr.aria-label]="star + ' star'">★</button>
                        }
                      </div>
                    </label>
                    <input [(ngModel)]="reviewOrderId" [ngModelOptions]="{ standalone: true }" placeholder="Order ID (required)"
                      class="w-full rounded-xl border border-neutral-300 bg-white px-4 py-2.5 text-sm outline-none transition focus:border-neutral-500 dark:border-neutral-700 dark:bg-neutral-900" />
                    <textarea [(ngModel)]="reviewComment" [ngModelOptions]="{ standalone: true }" rows="4" placeholder="Share your thoughts… (optional)"
                      class="w-full rounded-xl border border-neutral-300 bg-white px-4 py-2.5 text-sm outline-none transition focus:border-neutral-500 dark:border-neutral-700 dark:bg-neutral-900"></textarea>
                    @if (reviewError()) { <p class="text-sm text-red-500">{{ reviewError() }}</p> }
                    <div class="flex gap-2">
                      <button type="button" class="btn-primary flex-1" [disabled]="reviewSubmitting()" (click)="submitReview(p.id)">
                        {{ reviewSubmitting() ? 'Saving…' : (editingReviewId() ? 'Update review' : 'Submit review') }}
                      </button>
                      @if (editingReviewId()) { <button type="button" class="btn-secondary" (click)="cancelEdit()">Cancel</button> }
                    </div>
                    @if (reviewSuccess()) { <p class="text-sm text-emerald-600">{{ reviewSuccess() }}</p> }
                  </div>
                }
              </article>
            </div>

            <!-- Right: reviews list -->
            <article class="app-card p-6">
              <h3 class="mb-4 text-base font-semibold">
                {{ (ratingSummary()?.totalReviews ?? 0) }} review{{ (ratingSummary()?.totalReviews ?? 0) === 1 ? '' : 's' }}
              </h3>

              @if (reviewsLoading()) {
                <div class="space-y-4">
                  @for (s of [0,1,2]; track s) {
                    <div class="rounded-xl border border-neutral-200 p-4 dark:border-neutral-700">
                      <div class="mb-3 flex items-center gap-3">
                        <div class="h-9 w-9 animate-pulse rounded-full bg-neutral-200 dark:bg-neutral-800"></div>
                        <div class="space-y-1.5">
                          <div class="h-3 w-24 animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
                          <div class="h-2.5 w-16 animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
                        </div>
                      </div>
                      <div class="h-3 w-3/4 animate-pulse rounded bg-neutral-200 dark:bg-neutral-800"></div>
                    </div>
                  }
                </div>
              } @else {
                <div class="space-y-4">
                  @for (review of reviews(); track review.reviewId) {
                    <div class="rounded-xl border border-neutral-200 p-4 transition hover:border-neutral-300 dark:border-neutral-700 dark:hover:border-neutral-600">
                      <div class="mb-2 flex flex-wrap items-start justify-between gap-2">
                        <div class="flex items-center gap-3">
                          <span class="inline-flex h-9 w-9 items-center justify-center rounded-full bg-neutral-100 text-sm font-semibold text-neutral-600 dark:bg-neutral-800 dark:text-neutral-300">
                            {{ (review.userName || '?').charAt(0).toUpperCase() }}
                          </span>
                          <div>
                            <p class="font-medium">{{ review.userName }}</p>
                            <p class="text-xs text-neutral-500 dark:text-neutral-400">{{ review.createdAt | date: 'mediumDate' }}</p>
                          </div>
                        </div>
                        <div class="flex items-center gap-2">
                          <span class="text-sm font-medium text-amber-500">{{ '★'.repeat(review.rating) }}{{ '☆'.repeat(5 - review.rating) }}</span>
                          @if (auth.userId() === review.userId) {
                            <button (click)="startEdit(review)" class="text-xs text-neutral-500 underline dark:text-neutral-400">Edit</button>
                            <button (click)="deleteReview(p.id, review.reviewId)" class="text-xs text-red-500 underline">Delete</button>
                          }
                        </div>
                      </div>
                      @if (review.comment) { <p class="text-sm text-neutral-600 dark:text-neutral-300">{{ review.comment }}</p> }
                    </div>
                  } @empty {
                    <div class="flex flex-col items-center gap-3 py-12 text-center">
                      <span class="inline-flex h-14 w-14 items-center justify-center rounded-full bg-neutral-100 text-neutral-400 dark:bg-neutral-800">
                        <svg class="h-7 w-7" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.4"><path stroke-linecap="round" stroke-linejoin="round" d="M8.625 9.75a.375.375 0 11-.75 0 .375.375 0 01.75 0zm0 0H8.25m4.125 0a.375.375 0 11-.75 0 .375.375 0 01.75 0zm0 0H12m4.125 0a.375.375 0 11-.75 0 .375.375 0 01.75 0zm0 0h-.375M21 12c0 4.556-4.03 8.25-9 8.25a9.764 9.764 0 01-2.555-.337A5.972 5.972 0 015.41 20.97a5.969 5.969 0 01-.474-.065 4.48 4.48 0 00.978-2.025c.09-.457-.133-.901-.467-1.226C3.93 16.178 3 14.189 3 12c0-4.556 4.03-8.25 9-8.25s9 3.694 9 8.25z"/></svg>
                      </span>
                      <p class="font-medium">No reviews yet</p>
                      <p class="max-w-xs text-sm app-muted">Be the first to review this product and help other shoppers.</p>
                      @if (!auth.isAuthenticated()) {
                        <a routerLink="/account" class="btn-secondary mt-1">Sign in to review</a>
                      }
                    </div>
                  }
                </div>

                @if (totalPages() > 1) {
                  <div class="mt-5 flex items-center justify-between text-sm">
                    <button class="btn-secondary !px-3 !py-1.5 text-xs" [disabled]="currentPage() === 0" (click)="loadReviews(p.id, currentPage() - 1)">Previous</button>
                    <span class="text-neutral-500 dark:text-neutral-400">Page {{ currentPage() + 1 }} of {{ totalPages() }}</span>
                    <button class="btn-secondary !px-3 !py-1.5 text-xs" [disabled]="currentPage() >= totalPages() - 1" (click)="loadReviews(p.id, currentPage() + 1)">Next</button>
                  </div>
                }
              }
            </article>
          </div>
        </section>

        <!-- spacer so the mobile buy-bar never covers content -->
        <div class="h-20 lg:hidden"></div>
      </div>

      <!-- ── Mobile sticky buy bar ──────────────────────────────────────── -->
      <div class="fixed inset-x-0 bottom-0 z-30 border-t border-neutral-200 bg-white/90 px-4 py-3 backdrop-blur-xl lg:hidden dark:border-neutral-800 dark:bg-neutral-950/90">
        <div class="mx-auto flex max-w-7xl items-center gap-3">
          <div class="min-w-0">
            <p class="truncate text-xs app-muted">{{ p.name }}</p>
            <p class="font-semibold">{{ effectivePrice(p) | currency:'BDT':'৳' }}</p>
          </div>
          <button class="btn-primary ml-auto min-w-[55%] !rounded-full" [disabled]="!canAddToCart()" (click)="addToCart(p)">
            {{ addToCartLabel() }}
          </button>
        </div>
      </div>

      <!-- ── Size guide & fit modal ─────────────────────────────────────────── -->
      @if (sizeGuideOpen() && sizeChart(); as sc) {
        <div class="fixed inset-0 z-50 flex items-center justify-center p-4">
          <div class="absolute inset-0 bg-black/50 backdrop-blur-sm" (click)="closeSizeGuide()" aria-hidden="true"></div>

          <div class="relative z-10 flex max-h-[88vh] w-full max-w-lg flex-col overflow-hidden rounded-3xl bg-white shadow-2xl dark:bg-neutral-900">
            <div class="flex items-center justify-between border-b border-neutral-200 px-6 py-4 dark:border-neutral-800">
              <h3 class="text-lg font-bold tracking-tight">Size Guide &amp; Fit@if (sizeChartFit(); as fit) { <span class="ml-1 text-sm font-medium text-neutral-500 dark:text-neutral-400" data-testid="size-guide-fit">· {{ fit }}</span> }</h3>
              <button type="button" (click)="closeSizeGuide()" aria-label="Close" class="inline-flex h-9 w-9 items-center justify-center rounded-full text-neutral-500 transition hover:bg-neutral-100 dark:hover:bg-neutral-800">
                <svg class="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8"><path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12"/></svg>
              </button>
            </div>

            <div class="overflow-y-auto px-6 py-5">
              <!-- chart table -->
              <table class="w-full border-collapse overflow-hidden rounded-xl text-sm">
                <thead>
                  <tr class="bg-neutral-100 text-left dark:bg-neutral-800">
                    <th class="px-4 py-2.5 font-semibold">Size</th>
                    @for (col of sc.columns; track $index) { <th class="px-4 py-2.5 font-semibold">{{ col }} (in)</th> }
                  </tr>
                </thead>
                <tbody>
                  @for (row of sc.rows; track $index) {
                    <tr class="border-b border-neutral-100 odd:bg-white even:bg-neutral-50 dark:border-neutral-800 dark:odd:bg-neutral-900 dark:even:bg-neutral-800/40">
                      <td class="px-4 py-2.5 font-semibold">{{ row.size }}</td>
                      @for (cell of row.cells; track $index) { <td class="px-4 py-2.5 text-neutral-600 dark:text-neutral-300">{{ (cell.inch ?? cell.cm) ?? '—' }}</td> }
                    </tr>
                  }
                </tbody>
              </table>

              <!-- don't know your size (unless the admin switched it off for this fit) -->
              @if (finderOn()) {
              <button type="button" (click)="simulatorOpen.set(!simulatorOpen())" data-testid="size-finder-toggle"
                class="mt-5 flex w-full items-center justify-center gap-2 rounded-full border border-neutral-200 px-4 py-3 text-sm font-semibold transition hover:bg-neutral-50 dark:border-neutral-700 dark:hover:bg-neutral-800">
                <svg class="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.6"><path stroke-linecap="round" stroke-linejoin="round" d="M9.879 7.519c1.171-1.025 3.071-1.025 4.242 0 1.172 1.025 1.172 2.687 0 3.712-.203.179-.43.326-.67.442-.745.361-1.45.999-1.45 1.827v.75M12 17h.008v.008H12V17z"/><circle cx="12" cy="12" r="9"/></svg>
                {{ simulatorOpen() ? 'Hide size finder' : "Don't know your size? CLICK HERE" }}
              </button>

              <!-- ── sizing simulator ─────────────────────────────────────────── -->
              @if (simulatorOpen()) {
                <div data-testid="size-finder" class="mt-6 border-t border-neutral-200 pt-6 dark:border-neutral-800">
                  <h4 class="text-center text-lg font-bold tracking-tight">Sizing Simulator</h4>
                  <p class="mt-1 text-center text-xs font-semibold uppercase tracking-[0.2em] text-red-500">Proportional rule</p>

                  <!-- silhouette -->
                  <div class="relative mx-auto mt-6 flex h-56 w-44 items-center justify-center">
                    <svg viewBox="0 0 160 200" class="h-full w-full text-neutral-200 dark:text-neutral-700" fill="none" stroke="currentColor" stroke-width="2" stroke-dasharray="4 4">
                      <circle cx="80" cy="26" r="18"/>
                      <path d="M44 60 L20 78 L34 96 L44 88 L44 180 L116 180 L116 88 L126 96 L140 78 L116 60 Z"/>
                    </svg>
                    @for (m of simMeasurements(); track m.label) {
                      <span class="absolute rounded-full bg-white px-3 py-1 text-xs font-semibold shadow dark:bg-neutral-800"
                        [class.top-20]="$index === 0" [class.bottom-12]="$index !== 0"
                        [class.left-1]="$index !== 0" [class.right-6]="$index === 0">{{ m.label }}: {{ m.value ?? '—' }}</span>
                    }
                  </div>

                  <!-- view toggle -->
                  <div class="mt-4 flex items-center justify-center gap-5 text-sm">
                    <button type="button" (click)="simView.set('body')" class="inline-flex items-center gap-1.5 transition"
                      [class.font-bold]="simView() === 'body'" [class.text-neutral-400]="simView() !== 'body'">
                      <span class="inline-block h-2.5 w-2.5 rounded-full border" [class.bg-neutral-900]="simView()==='body'" [class.dark:bg-white]="simView()==='body'"></span>
                      Body Silhouette
                    </button>
                    <button type="button" (click)="simView.set('garment')" class="inline-flex items-center gap-1.5 transition"
                      [class.font-bold]="simView() === 'garment'" [class.text-neutral-400]="simView() !== 'garment'">
                      <span class="inline-block h-2.5 w-2.5 rounded-full border" [class.bg-neutral-900]="simView()==='garment'" [class.dark:bg-white]="simView()==='garment'"></span>
                      Garment Fit
                    </button>
                  </div>

                  <!-- recommendation row -->
                  <div class="mt-5 grid grid-cols-3 gap-2 border-y border-neutral-200 py-4 text-center dark:border-neutral-800">
                    <div><p class="text-xs text-neutral-400">Height Size</p><p class="mt-1 text-lg font-bold" data-testid="finder-height-size">{{ heightSize() }}</p></div>
                    <div><p class="text-xs text-neutral-400">Weight Size</p><p class="mt-1 text-lg font-bold" data-testid="finder-weight-size">{{ weightSize() }}</p></div>
                    <div><p class="text-xs text-red-500">Recommended</p><p class="mt-1 text-lg font-bold text-red-600" data-testid="finder-recommended">{{ recommendedSize() }}</p></div>
                  </div>

                  <!-- inputs -->
                  <div class="mt-5 space-y-4">
                    <div class="flex items-center justify-between">
                      <span class="text-sm font-semibold">Height (ft)</span>
                      <div class="inline-flex items-center rounded-xl border border-neutral-200 dark:border-neutral-700">
                        <button type="button" (click)="adjustHeightFt(-1)" class="h-10 w-10 text-lg">−</button>
                        <span class="w-10 text-center text-sm font-semibold tabular-nums">{{ simHeightFt() }}</span>
                        <button type="button" (click)="adjustHeightFt(1)" class="h-10 w-10 text-lg">+</button>
                      </div>
                    </div>
                    <div class="flex items-center justify-between">
                      <span class="text-sm font-semibold">Height (in)</span>
                      <div class="inline-flex items-center rounded-xl border border-neutral-200 dark:border-neutral-700">
                        <button type="button" (click)="adjustHeightIn(-1)" class="h-10 w-10 text-lg">−</button>
                        <span class="w-10 text-center text-sm font-semibold tabular-nums">{{ simHeightIn() }}</span>
                        <button type="button" (click)="adjustHeightIn(1)" class="h-10 w-10 text-lg">+</button>
                      </div>
                    </div>
                    <div class="flex items-center justify-between gap-4">
                      <span class="text-sm font-semibold">Weight (kg)</span>
                      <div class="flex flex-1 items-center gap-3">
                        <input type="range" min="35" max="130" [ngModel]="simWeightKg()" (ngModelChange)="simWeightKg.set(+$event)" [ngModelOptions]="{ standalone: true }" class="flex-1 accent-neutral-900 dark:accent-white" />
                        <span class="w-10 text-right text-sm font-semibold tabular-nums">{{ simWeightKg() }}</span>
                      </div>
                    </div>
                  </div>
                </div>
              }
              }
            </div>
          </div>
        </div>
      }
    } @else {
      <p class="app-muted">Product not found.</p>
    }
  `,
  styles: [`
    .no-scrollbar::-webkit-scrollbar { display: none; }
    .no-scrollbar { -ms-overflow-style: none; scrollbar-width: none; }

    @keyframes fadeImg { from { opacity: .35; } to { opacity: 1; } }
    .fade-img { animation: fadeImg .45s ease; }

    .acc-trigger {
      display: flex; width: 100%; align-items: center; justify-content: space-between;
      padding: 1rem 0; font-weight: 600; font-size: 0.9rem; text-align: left;
      transition: color .15s ease;
    }
    .acc-chevron { height: 1.05rem; width: 1.05rem; flex-shrink: 0; color: rgb(115 115 115); transition: transform .3s ease; }
    @keyframes accIn { from { opacity: 0; transform: translateY(-6px); } to { opacity: 1; transform: none; } }
    .acc-panel { padding-bottom: 1.1rem; animation: accIn .3s ease both; }
  `]
})
export class ProductDetailPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  protected readonly store = inject(EcommerceStore);
  private readonly api = inject(ApiService);
  protected readonly auth = inject(AuthService);
  private readonly recents = inject(RecentlyViewedService);
  private readonly pixel = inject(PixelService);
  private readonly seo = inject(SeoService);
  private readonly destroyRef = inject(DestroyRef);

  // ── product / stock ────────────────────────────────────────────────────────
  protected readonly loading     = signal(true);
  protected readonly product     = signal<ApiProduct | null>(null);
  protected readonly stockStatus = signal<ApiStockStatus | null>(null);
  protected readonly quantity    = signal(1);
  protected readonly cartMessage = signal('');
  protected readonly cartMessageError = signal(false);

  // ── images ────────────────────────────────────────────────────────────────
  /** Every picture of the product. */
  private readonly allImages         = signal<ApiProductImage[]>([]);
  /**
   * The pictures on show: those of the chosen colour first, when it has any,
   * then the ones that suit every choice. Another colour's pictures are never
   * shown for this one: with none of its own and no general ones, the page
   * falls back to the product's main picture.
   */
  protected readonly images          = computed<ApiProductImage[]>(() => {
    const all = this.allImages();
    const chosen = new Set(Object.values(this.selectedChoices()));
    const own = all.filter((i) => i.optionValueId && chosen.has(i.optionValueId));
    const general = all.filter((i) => !i.optionValueId);
    return [...own, ...general];
  });
  protected readonly selectedImageId = signal<number | null>(null);

  // ── variants ──────────────────────────────────────────────────────────────
  protected readonly variants      = signal<ApiVariant[]>([]);
  protected readonly selectedSize  = signal<string | null>(null);
  /** The fit picked, for a product that comes in fits; null otherwise. */
  protected readonly selectedFit   = signal<string | null>(null);

  // ── custom (made-to-order) sizing ───────────────────────────────────────────
  protected readonly customSelected = signal(false);
  protected readonly customValues   = signal<Record<string, string>>({});
  protected readonly customComments = signal('');
  protected readonly sizeGuideOpen  = signal(false);

  // ── sizing simulator ("Don't know your size?") ──────────────────────────────
  protected readonly simulatorOpen = signal(false);
  protected readonly simView       = signal<'body' | 'garment'>('garment');
  protected readonly simHeightFt   = signal(5);
  protected readonly simHeightIn   = signal(8);
  protected readonly simWeightKg   = signal(70);
  /** The admin's size finder rules; until they load (or if they can't), the standard ones. */
  protected readonly sizeFinder    = signal<ApiSizeFinder | null>(null);

  // ── related ───────────────────────────────────────────────────────────────
  protected readonly related = signal<ApiProduct[]>([]);

  // ── store settings + automatic discounts (Phase 9) ─────────────────────────
  protected readonly settings        = signal<ApiStoreSettings | null>(null);
  protected readonly activeDiscounts  = signal<ApiActiveDiscount[]>([]);
  /** Knows which main category a subcategory sits under, so its discounts apply here too. */
  private readonly discountsStore = inject(DiscountsStore);
  protected readonly sizeUnit         = signal<'cm' | 'inch'>('cm');

  // ── rating summary / reviews ──────────────────────────────────────────────
  protected readonly ratingSummary  = signal<ApiRatingSummary | null>(null);
  protected readonly reviews        = signal<ApiReview[]>([]);
  protected readonly reviewsLoading = signal(false);
  protected readonly currentPage    = signal(0);
  protected readonly totalPages     = signal(0);

  // ── review form ───────────────────────────────────────────────────────────
  protected readonly reviewRating     = signal(5);
  protected readonly reviewSubmitting = signal(false);
  protected readonly reviewError      = signal('');
  protected readonly reviewSuccess    = signal('');
  protected readonly editingReviewId  = signal<string | null>(null);
  protected reviewOrderId = '';
  protected reviewComment = '';

  // ── PDP UI state ────────────────────────────────────────────────────────────
  protected readonly openSection = signal<string | null>('details');
  protected toggleSection(name: string): void {
    this.openSection.update((cur) => (cur === name ? null : name));
  }

  protected readonly trust = [
    { icon: 'truck',   title: 'Nationwide delivery', sub: 'Fast, reliable shipping' },
    { icon: 'refresh', title: 'Easy exchanges',      sub: '3-day, hassle-free' },
    { icon: 'shield',  title: 'Secure checkout',     sub: 'Protected payments' },
  ];

  // ── computed: variant state ────────────────────────────────────────────────

  private static readonly FIT_LABELS: Record<string, string> = { DROP_SHOULDER: 'Drop Shoulder', REGULAR_FIT: 'Regular Fit' };

  /** The fits this product comes in, Drop Shoulder first; empty when it has none. */
  // ── the product's own options: colour, and anything else ──────────────────
  protected readonly productOptions = computed<ApiProductOption[]>(() => this.product()?.options ?? []);
  /** A couple product ("his & her"): the built-in option For: Him / Her; the customer picks his size and her size. */
  protected readonly isCouple = computed(() => this.productOptions().some((o) => o.id === ProductDetailPage.COUPLE));
  /** The options the customer chooses (colour…): all but the couple one, which the size rows stand for. */
  protected readonly shownOptions = computed(() => this.productOptions().filter((o) => o.id !== ProductDetailPage.COUPLE));
  private static readonly COUPLE = 'couple';

  // ── couple product: her size ────────────────────────────────────────────────
  protected readonly herSize = signal<string | null>(null);
  /** Her pieces in the chosen fit and colour. */
  private readonly herVariants = computed(() => {
    if (!this.isCouple()) return [] as ApiVariant[];
    const chosen = this.selectedChoices();
    const others = this.shownOptions();
    const fit = this.selectedFit();
    const fits = this.availableFits().length > 0;
    return this.variants().filter((v) =>
      (v.options ?? []).some((c) => c.optionId === ProductDetailPage.COUPLE && c.valueId === 'her')
      && others.every((o) => (v.options ?? []).some((c) => c.optionId === o.id && c.valueId === chosen[o.id]))
      && (!fits || v.fit === fit));
  });
  protected readonly herSizes = computed(() =>
    ProductDetailPage.inSizeOrder([...new Set(this.herVariants().map((v) => v.size).filter((s): s is string => !!s))]));
  protected readonly herVariant = computed<ApiVariant | null>(() =>
    this.herVariants().find((v) => (v.size ?? null) === this.herSize()) ?? null);

  protected isHerSizeAvailable(size: string): boolean {
    return this.herVariants().some((v) => v.size === size && (v.stockQuantity == null || v.stockQuantity > 0));
  }

  protected selectHerSize(size: string): void {
    this.herSize.set(size);
  }

  /** After the fit or colour changes: her size stays when that combination has it, else she picks again. */
  private keepHerSize(): void {
    const size = this.herSize();
    if (size && !this.isHerSizeAvailable(size)) this.herSize.set(null);
  }

  /** Conventional clothing size order; unknown values after, alphabetically. */
  private static inSizeOrder(sizes: string[]): string[] {
    const order = ['XS', 'S', 'M', 'L', 'XL', 'XXL', 'XXXL'];
    return [...sizes].sort((a, b) => {
      const ia = order.indexOf(a);
      const ib = order.indexOf(b);
      if (ia >= 0 && ib >= 0) return ia - ib;
      if (ia >= 0) return -1;
      if (ib >= 0) return 1;
      return a.localeCompare(b);
    });
  }
  /** The choice made for each option: option id to value id. One of each, once the variants have loaded. */
  protected readonly selectedChoices = signal<Record<string, string>>({});
  /** The variants of the chosen combination: every variant, for a product with no options. */
  protected readonly optionVariants = computed(() => {
    const options = this.productOptions();
    if (options.length === 0) return this.variants();
    const chosen = this.selectedChoices();
    return this.variants().filter((v) => options.every((o) =>
      (v.options ?? []).some((c) => c.optionId === o.id && c.valueId === chosen[o.id])));
  });

  protected choiceName(option: ApiProductOption): string {
    return option.values.find((v) => v.id === this.selectedChoices()[option.id])?.value ?? '';
  }

  /** True when this choice, with the other options as they are chosen now, has something in stock. */
  protected isChoiceAvailable(optionId: string, valueId: string): boolean {
    const chosen = { ...this.selectedChoices(), [optionId]: valueId };
    return this.variants().some((v) =>
      (v.stockQuantity == null || v.stockQuantity > 0)
      && this.productOptions().every((o) => (v.options ?? []).some((c) => c.optionId === o.id && c.valueId === chosen[o.id])));
  }

  /** Picks a choice, keeping the fit and size where the new combination has them in stock. */
  protected selectChoice(optionId: string, valueId: string): void {
    if (this.selectedChoices()[optionId] === valueId) return;
    const fit = this.selectedFit();
    const size = this.selectedSize();
    this.selectedChoices.update((c) => ({ ...c, [optionId]: valueId }));
    this.customSelected.set(false);
    if (!fit || !this.availableFits().includes(fit)) this.selectedFit.set(this.availableFits()[0] ?? null);
    if (!(size && this.isSizeAvailable(size))) {
      this.selectedSize.set(this.availableSizes().find((s) => this.isSizeAvailable(s)) ?? null);
    }
    this.keepHerSize();
    // The chosen colour's pictures, from the first.
    const first = this.images()[0];
    if (first) this.selectedImageId.set(first.id);
  }

  /** The fits on offer, in the shop's order of fits (the server lists sizes in that order). */
  protected readonly availableFits = computed(() =>
    [...new Set(this.optionVariants().map((v) => v.fit).filter((f): f is string => !!f))]);

  /** The sizes on offer right now: those of the picked fit, or all of them when there are no fits. */
  protected readonly fitVariants = computed(() => {
    const fit = this.selectedFit();
    return this.availableFits().length === 0 ? this.optionVariants() : this.optionVariants().filter((v) => v.fit === fit);
  });

  /** The shop's size chart library; a product names the chart it shows by id. */
  private readonly sizeCharts = signal<ApiSizeChartEntry[]>([]);

  /**
   * This product's chart from the library: the picked fit's chart while a fit
   * is picked, otherwise the product's. The server has already worked out which
   * that is - the product's own for the fit, the fit's, the product's own, its
   * category's, or the default. Null when the library has nothing for it (or
   * has not arrived).
   */
  private readonly libraryChart = computed(() => {
    const id = this.chartIdFor(this.selectedFit());
    const chart = id == null ? null : this.sizeCharts().find((c) => c.id === id)?.chart ?? null;
    return chart && chart.rows?.length > 0 ? chart : null;
  });

  /**
   * The size chart to show: the product's chart from the library. A shop that
   * has no library yet falls back to the charts kept in its settings - the
   * picked fit's own, or the general one.
   */
  protected readonly sizeChart = computed(() => {
    const fromLibrary = this.libraryChart();
    if (fromLibrary) return fromLibrary;
    const settings = this.settings();
    const fit = this.selectedFit();
    const own = fit ? settings?.fitSizeCharts?.[fit] : null;
    return own && own.rows?.length > 0 ? own : settings?.sizeChart ?? null;
  });

  /**
   * "Drop Shoulder" while the chart on screen is that fit's own, so the customer
   * can see the measurements are for what they picked; empty while the general
   * chart is standing in.
   */
  protected readonly sizeChartFit = computed(() => {
    const fit = this.selectedFit();
    if (this.libraryChart()) {
      // Named when the picked fit's chart is its own: not the same as the product's, or another fit's.
      const mine = this.chartIdFor(fit);
      const others = [this.product()?.effectiveSizeChartId ?? null,
        ...this.availableFits().filter((f) => f !== fit).map((f) => this.chartIdFor(f))];
      return fit && others.some((id) => id !== mine) ? this.fitLabelOf(fit) : '';
    }
    const own = fit ? this.settings()?.fitSizeCharts?.[fit] : null;
    return fit && own && own.rows?.length > 0 ? this.fitLabelOf(fit) : '';
  });

  /** The library chart id a fit shows on this product (null for none); the product's chart when no fit is given. */
  private chartIdFor(fit: string | null): number | null {
    const p = this.product();
    if (!p) return null;
    if (!fit) return p.effectiveSizeChartId ?? null;
    const byFit = p.effectiveFitSizeChartIds?.[fit];
    if (byFit != null) return byFit;
    // A server from before the fit list: only Regular Fit had a chart of its own.
    return (fit === 'REGULAR_FIT' ? p.effectiveRegularFitSizeChartId : null) ?? p.effectiveSizeChartId ?? null;
  }

  protected fitLabelOf(fit: string | null): string {
    if (!fit) return '';
    return this.variants().find((v) => v.fit === fit)?.fitLabel ?? ProductDetailPage.FIT_LABELS[fit] ?? fit;
  }

  /** Picks a fit, keeping the size if that fit has it in stock, else its first size in stock. */
  protected selectFit(fit: string): void {
    if (this.selectedFit() === fit) return;
    const size = this.selectedSize();
    this.selectedFit.set(fit);
    this.customSelected.set(false);
    this.keepHerSize();
    if (size && this.isSizeAvailable(size)) return;
    this.selectedSize.set(this.availableSizes().find((s) => this.isSizeAvailable(s)) ?? null);
  }

  protected readonly availableSizes = computed(() => {
    const set = new Set<string>();
    for (const v of this.fitVariants()) {
      if (v.size) set.add(v.size);
    }
    // Conventional clothing size order; unknown values append alphabetically.
    const order = ['XS', 'S', 'M', 'L', 'XL', 'XXL', 'XXXL'];
    return Array.from(set).sort((a, b) => {
      const ia = order.indexOf(a);
      const ib = order.indexOf(b);
      if (ia >= 0 && ib >= 0) return ia - ib;
      if (ia >= 0) return -1;
      if (ib >= 0) return 1;
      return a.localeCompare(b);
    });
  });

  protected readonly selectedVariant = computed<ApiVariant | null>(() => {
    if (this.variants().length === 0) return null;
    const size = this.selectedSize();
    return this.fitVariants().find((v) => (v.size ?? null) === size) ?? null;
  });

  // ── custom sizing computed ──────────────────────────────────────────────────
  // Made to measure isn't offered for a couple product: two people's measurements would be needed.
  protected readonly customEnabled    = computed(() => !!this.product()?.customSizeEnabled && !this.isCouple());
  protected readonly customSurchargeAmt = computed(() => this.product()?.customSizeSurcharge ?? 0);
  protected readonly customNoteText   = computed(() => this.product()?.customSizeNote?.trim() || 'Enter Custom Measurements');
  /** Measurement inputs mirror the (global) size-chart columns; fall back to Chest/Length. */
  protected readonly customColumns    = computed(() => {
    const cols = this.sizeChart()?.columns;
    return cols && cols.length > 0 ? cols : ['Chest', 'Length'];
  });
  protected readonly customValid = computed(() => {
    if (!this.customSelected()) return true;
    const vals = this.customValues();
    return this.customColumns().every((c) => {
      const v = vals[c];
      return v != null && String(v).trim() !== '' && !isNaN(Number(v));
    });
  });

  protected setCustomValue(col: string, val: string): void {
    this.customValues.update((m) => ({ ...m, [col]: val }));
  }

  protected selectCustom(): void {
    this.customSelected.set(true);
    this.selectedSize.set(null);
  }

  // ── size finder: the admin's table for the picked fit ─────────────────────
  /** The rules the shop started with, used until the admin's load (or if they can't). */
  private static readonly STANDARD_RULES: ApiSizeFinderRule[] = [
    { size: 'S', heightUpToIn: 64, weightUpToKg: 54 },
    { size: 'M', heightUpToIn: 67, weightUpToKg: 64 },
    { size: 'L', heightUpToIn: 70, weightUpToKg: 77 },
    { size: 'XL', heightUpToIn: 72, weightUpToKg: 89 },
    { size: 'XXL', heightUpToIn: 75, weightUpToKg: 104 },
    { size: '3XL', heightUpToIn: null, weightUpToKg: null },
  ];

  /** The table for the fit the customer picked, or the "no fit" table for a product without fits. */
  private readonly finderTable = computed(() => {
    const f = this.sizeFinder();
    if (!f) return { enabled: true, rules: ProductDetailPage.STANDARD_RULES };
    const fit = this.availableFits().length > 0 ? this.selectedFit() : null;
    return (fit && f.fits[fit]) || f.general;
  });

  /** Whether "Don't know your size?" is offered: on for the shop and for this fit. */
  protected readonly finderOn = computed(() => (this.sizeFinder()?.enabled ?? true) && this.finderTable().enabled && this.finderTable().rules.length > 0);

  /** The first size whose "up to" covers the value; the largest size when none does. */
  private sizeFor(value: number, limit: (r: ApiSizeFinderRule) => number | null): number {
    const rules = this.finderTable().rules;
    const i = rules.findIndex((r) => limit(r) == null || value <= limit(r)!);
    return i >= 0 ? i : rules.length - 1;
  }

  protected readonly simHeightCm = computed(() => Math.round((this.simHeightFt() * 12 + this.simHeightIn()) * 2.54));

  private readonly heightIndex = computed(() => this.sizeFor(this.simHeightFt() * 12 + this.simHeightIn(), (r) => r.heightUpToIn));
  private readonly weightIndex = computed(() => this.sizeFor(this.simWeightKg(), (r) => r.weightUpToKg));

  /** The size the customer's height gives. */
  protected readonly heightSize = computed(() => this.finderTable().rules[this.heightIndex()]?.size ?? '—');

  /** The size the customer's weight gives. */
  protected readonly weightSize = computed(() => this.finderTable().rules[this.weightIndex()]?.size ?? '—');

  /** Recommended size = the larger of the two. */
  protected readonly recommendedSize = computed(() =>
    this.finderTable().rules[Math.max(this.heightIndex(), this.weightIndex())]?.size ?? '—');

  /** Chest/Length (inch) of the recommended size from the chart, for the silhouette. */
  protected readonly simMeasurements = computed<{ label: string; value: number | null }[]>(() => {
    const chart = this.sizeChart();
    if (!chart) return [];
    const row = chart.rows.find((r) => r.size === this.recommendedSize());
    if (!row) return [];
    // "Body Silhouette" trims a couple inches off chest for a body (vs garment) read.
    const ease = this.simView() === 'body' ? 2 : 0;
    return chart.columns.map((col, i) => {
      const cell = row.cells[i];
      const inch = cell?.inch ?? cell?.cm ?? null;
      const adj = inch != null && /chest/i.test(col) ? inch - ease : inch;
      return { label: col, value: adj };
    });
  });

  protected adjustHeightFt(delta: number): void { this.simHeightFt.update((v) => Math.max(3, Math.min(7, v + delta))); }
  protected adjustHeightIn(delta: number): void { this.simHeightIn.update((v) => Math.max(0, Math.min(11, v + delta))); }

  /** Index of the currently shown image (for the counter / nav). */
  protected readonly currentImageIndex = computed(() => {
    const id = this.selectedImageId();
    const idx = this.images().findIndex((i) => i.id === id);
    return idx >= 0 ? idx : 0;
  });

  /** Stock status text driven by variant if one is selected, else by product. */
  protected readonly effectiveStockStatus = computed<'IN_STOCK' | 'LOW_STOCK' | 'OUT_OF_STOCK' | null>(() => {
    const variant = this.selectedVariant();
    if (variant) {
      const qty = variant.stockQuantity ?? 0;
      if (qty <= 0) return 'OUT_OF_STOCK';
      if (qty <= 3) return 'LOW_STOCK';
      return 'IN_STOCK';
    }
    const s = this.stockStatus();
    if (!s) return null;
    if (s.stockStatus === 'IN_STOCK' || s.stockStatus === 'LOW_STOCK' || s.stockStatus === 'OUT_OF_STOCK') {
      return s.stockStatus;
    }
    return s.isAvailable === false ? 'OUT_OF_STOCK' : 'IN_STOCK';
  });

  /**
   * How many are left for what the customer is looking at: the chosen size, or
   * every size together before one is chosen. Null when stock isn't counted.
   */
  protected readonly stockCount = computed<number | null>(() => {
    const variant = this.selectedVariant();
    if (variant) {
      // A couple product: as many as the fewer of his size and her size.
      const her = this.isCouple() ? this.herVariant() : null;
      const counts = [variant.stockQuantity, her?.stockQuantity].filter((q): q is number => q != null);
      return counts.length ? Math.min(...counts) : null;
    }
    const counted = this.variants().map((v) => v.stockQuantity).filter((q): q is number => q != null);
    if (counted.length > 0) return counted.reduce((sum, q) => sum + Math.max(0, q), 0);
    return this.stockStatus()?.stockQuantity ?? null;
  });

  /** The stock line: the real number when the admin turned quantities on for this product or its category. */
  protected stockText(status: 'IN_STOCK' | 'LOW_STOCK' | 'OUT_OF_STOCK'): string {
    if (status === 'OUT_OF_STOCK') return 'Out of stock';
    const count = this.stockCount();
    if (this.product()?.showStockQuantity && count != null && count > 0) {
      return status === 'LOW_STOCK' ? `Only ${count} left` : `${count} in stock`;
    }
    return status === 'IN_STOCK' ? 'In stock' : 'Only a few left';
  }

  protected readonly canAddToCart = computed(() => {
    // Custom (made-to-order): only requires all measurements filled.
    if (this.customSelected()) return this.customEnabled() && this.customValid();
    const hasVariants = this.variants().length > 0;
    if (hasVariants && !this.selectedVariant()) return false;
    if (this.isCouple()) {
      const her = this.herVariant();
      if (!her || (her.stockQuantity != null && her.stockQuantity <= 0)) return false;
    }
    const status = this.effectiveStockStatus();
    return status !== 'OUT_OF_STOCK';
  });

  protected readonly addToCartLabel = computed(() => {
    if (this.customSelected()) return this.customValid() ? 'Add to cart' : 'Enter measurements';
    if (this.variants().length > 0 && !this.selectedVariant()) {
      if (this.availableSizes().length > 0 && !this.selectedSize()) return this.isCouple() ? 'Select his size' : 'Select a size';
      return 'Select options';
    }
    if (this.isCouple() && !this.herVariant()) return 'Select her size';
    if (this.effectiveStockStatus() === 'OUT_OF_STOCK') return 'Out of stock';
    return 'Add to cart';
  });

  // ── gallery nav ─────────────────────────────────────────────────────────────

  protected prevImage(): void {
    const imgs = this.images();
    if (imgs.length < 2) return;
    const prev = (this.currentImageIndex() - 1 + imgs.length) % imgs.length;
    this.selectedImageId.set(imgs[prev].id);
  }

  protected nextImage(): void {
    const imgs = this.images();
    if (imgs.length < 2) return;
    const next = (this.currentImageIndex() + 1) % imgs.length;
    this.selectedImageId.set(imgs[next].id);
  }

  protected scrollTo(id: string): void {
    if (typeof document === 'undefined') return;
    document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  protected openSizeGuide(): void {
    this.sizeGuideOpen.set(true);
    this.simulatorOpen.set(false);
  }

  protected closeSizeGuide(): void {
    this.sizeGuideOpen.set(false);
  }

  // ── lifecycle ─────────────────────────────────────────────────────────────

  ngOnInit(): void {
    this.api.getSizeCharts().pipe(catchError(() => of([] as ApiSizeChartEntry[]))).subscribe((charts) => this.sizeCharts.set(charts));
    this.api.getSizeFinder().pipe(catchError(() => of(null))).subscribe((f) => this.sizeFinder.set(f));
    // Store settings + active discounts are product-independent — load once.
    this.api.getStoreSettings().pipe(catchError(() => of(null)))
      .subscribe((s) => this.settings.set(s));
    this.api.getActiveDiscounts().pipe(catchError(() => of([] as ApiActiveDiscount[])))
      .subscribe((d) => this.activeDiscounts.set(d));

    // Re-load whenever the :id changes. Clicking a related / recently-viewed
    // product navigates to a new id while this component is REUSED, so we must
    // react to paramMap rather than read the snapshot once (otherwise the page
    // URL changes but the content never updates).
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      const idParam = params.get('id');
      const id = idParam ? Number(idParam) : NaN;
      if (isNaN(id)) { this.loading.set(false); return; }
      this.loadProduct(id);
    });
  }

  /** Loads one product, resetting all per-product state first. */
  private loadProduct(id: number): void {
    // Clear the previous product so its data can't bleed through on reuse.
    this.loading.set(true);
    this.product.set(null);
    this.allImages.set([]);
    this.selectedImageId.set(null);
    this.variants.set([]);
    this.selectedSize.set(null);
    this.selectedFit.set(null);
    this.selectedChoices.set({});
    this.customSelected.set(false);
    this.customValues.set({});
    this.customComments.set('');
    this.sizeGuideOpen.set(false);
    this.related.set([]);
    this.reviews.set([]);
    this.ratingSummary.set(null);
    this.stockStatus.set(null);
    this.quantity.set(1);
    this.cartMessage.set('');
    if (typeof window !== 'undefined') window.scrollTo({ top: 0, behavior: 'auto' });

    // Record the visit immediately so the carousel updates even if the
    // product fetch later fails.
    this.recents.track(id);

    this.api.getProductById(id).pipe(catchError(() => of(null))).subscribe((p) => {
      this.product.set(p);
      this.loading.set(false);
      if (p) {
        this.loadStock(p.id);
        this.loadReviews(p.id, 0);
        this.loadRatingSummary(p.id);
        this.loadImages(p.id);
        this.loadVariants(p.id);
        this.loadRelated(p.id);
        this.pixel.viewContent(p.id, p.name, this.effectivePrice(p));
        this.applySeo(p);
        // From the "delivered" email's "review on our website" link: go to the reviews once they're drawn.
        if (this.route.snapshot.fragment === 'reviews') setTimeout(() => this.scrollTo('reviews'), 500);
      }
    });
  }

  // ── images ────────────────────────────────────────────────────────────────

  private loadImages(productId: number): void {
    this.api.getProductImages(productId)
      .pipe(catchError(() => of([] as ApiProductImage[])))
      .subscribe((imgs) => {
        this.allImages.set(imgs);
        const shown = this.images();
        const primary = shown.find((i) => i.isPrimary) ?? shown[0];
        if (primary) {
          this.selectedImageId.set(primary.id);
        }
      });
  }

  protected activeImageUrl(p: ApiProduct): string {
    const id = this.selectedImageId();
    if (id != null) {
      const found = this.images().find((i) => i.id === id);
      if (found) return found.url;
    }
    const primary = this.images().find((i) => i.isPrimary);
    if (primary) return primary.url;
    return p.imageUrl;
  }

  // ── variants ──────────────────────────────────────────────────────────────

  private loadVariants(productId: number): void {
    this.api.getProductVariants(productId)
      .pipe(catchError(() => of([] as ApiVariant[])))
      .subscribe((vs) => {
        this.variants.set(vs);
        // A product with options opens on the first combination that is in
        // stock (the first of all, when nothing is).
        const opening = vs.find((v) => (v.options ?? []).length > 0 && (v.stockQuantity == null || v.stockQuantity > 0))
          ?? vs.find((v) => (v.options ?? []).length > 0);
        this.selectedChoices.set(Object.fromEntries((opening?.options ?? []).map((c) => [c.optionId, c.valueId])));
        // A couple product: the size row is his; her size has a row of its own.
        if (this.isCouple()) this.selectedChoices.update((c) => ({ ...c, [ProductDetailPage.COUPLE]: 'him' }));
        this.herSize.set(null);
        const firstImage = this.images()[0];
        if (firstImage && opening) this.selectedImageId.set(firstImage.id);
        // A product that comes in fits opens on Drop Shoulder, or on the one fit it has.
        this.selectedFit.set(this.availableFits()[0] ?? null);
        // Auto-select the first in-stock size for a smoother UX.
        const firstSize = this.availableSizes().find((s) => this.isSizeAvailable(s));
        if (firstSize) this.selectedSize.set(firstSize);
      });
  }

  protected selectSize(s: string): void {
    this.selectedSize.set(s);
    this.customSelected.set(false);
  }

  protected isSizeAvailable(size: string): boolean {
    return this.fitVariants().some((v) =>
      v.size === size &&
      (v.stockQuantity == null || v.stockQuantity > 0)
    );
  }

  // ── related ───────────────────────────────────────────────────────────────

  private loadRelated(productId: number): void {
    this.api.getRelatedProducts(productId, 8)
      .pipe(catchError(() => of([] as ApiProduct[])))
      .subscribe((items) => this.related.set(items));
  }

  // ── stock / rating ────────────────────────────────────────────────────────

  private loadStock(id: number): void {
    this.api.getProductStockStatus(id).pipe(catchError(() => of(null))).subscribe((s) => {
      this.stockStatus.set(s);
    });
  }

  private loadRatingSummary(productId: number): void {
    this.api.getRatingSummary(productId).pipe(catchError(() => of(null))).subscribe((rs) => {
      this.ratingSummary.set(rs);
    });
  }

  /** Base unit price before automatic discounts (variant override or product sale price). */
  /**
   * What this product costs to deliver, when the shop has set a charge for it or
   * for its category. Null when nothing is set, in which case the usual area
   * price applies and checkout is the honest place to show it.
   */
  protected deliveryNote(p: ApiProduct): { label: string; free: boolean } | null {
    const charge = p.shippingCharge ?? p.categoryShippingCharge ?? null;
    if (charge == null) return null;
    if (charge === 0) return { label: 'Free delivery', free: true };
    return { label: `Delivery ৳${charge.toLocaleString()}`, free: false };
  }

  /**
   * "bKash payment only", when this product (or its category) allows fewer ways to
   * pay than the shop does. Null when it can be paid every way the shop takes.
   */
  protected paymentNote(p: ApiProduct): string | null {
    const blocked = p.blockedPaymentMethods ?? [];
    if (!blocked.length) return null;
    const s = this.settings();
    const shop = ([['CASH', s?.paymentCodEnabled], ['BKASH', s?.paymentBkashEnabled], ['CARD', s?.paymentCardEnabled]] as const)
      .filter(([, on]) => on !== false).map(([m]) => m as string);
    const left = shop.filter((m) => !blocked.includes(m));
    if (left.length === shop.length || left.length === 0) return null;
    const names: Record<string, string> = { CASH: 'Cash on delivery', BKASH: 'bKash payment', CARD: 'Card payment' };
    return left.map((m) => names[m]).join(' or ') + ' only';
  }

  protected basePrice(p: ApiProduct): number {
    const v = this.selectedVariant();
    // A fit's or a size's own price, with the product's sale off it too.
    if (v?.priceOverride != null) return ownPriceAfterSale(p, v.priceOverride);
    return baseProductPrice(p.price, p.discountPrice);
  }

  /** The price before the product's sale: the picked fit's or size's own price, else the product's. */
  protected regularPrice(p: ApiProduct): number {
    return this.selectedVariant()?.priceOverride ?? p.price;
  }

  /** Unit price after automatic product/category/global discounts. */
  protected effectivePrice(p: ApiProduct): number {
    return effectiveUnitPrice(this.basePrice(p), p.id, p.categoryId, this.discountsStore.discountsFor(p.categoryId),
      isDiscountExcluded(p));
  }

  /** True when an automatic discount further reduces the base price. */
  protected hasAutoDiscount(p: ApiProduct): boolean {
    return this.effectivePrice(p) < this.basePrice(p) - 0.001;
  }

  // Variant-agnostic pricing for the "you may also like" cards — these are OTHER
  // products, so they must not inherit the main product's selected variant.
  protected listBasePrice(p: ApiProduct): number {
    return baseProductPrice(p.price, p.discountPrice);
  }
  protected listEffectivePrice(p: ApiProduct): number {
    return effectiveUnitPrice(this.listBasePrice(p), p.id, p.categoryId, this.discountsStore.discountsFor(p.categoryId));
  }
  protected listHasDiscount(p: ApiProduct): boolean {
    return this.listEffectivePrice(p) < this.listBasePrice(p) - 0.001;
  }

  /** Sets per-product title/OG/Twitter meta + Product JSON-LD for SEO/sharing. */
  private applySeo(p: ApiProduct): void {
    const origin = typeof window !== 'undefined' ? window.location.origin : '';
    const url = origin ? `${origin}/product/${p.id}` : undefined;
    const description = (p.description ?? '').trim() || `${p.name} — shop now at Erezer.`;
    this.seo.update({
      title: p.name,
      description,
      image: p.imageUrl,
      url,
      type: 'product',
    });
    this.seo.setProductJsonLd({
      name: p.name,
      description,
      image: p.imageUrl,
      brand: p.brand ?? undefined,
      price: this.effectivePrice(p),
      currency: 'BDT',
      availability: p.isAvailable === false || p.stockQuantity === 0 ? 'OutOfStock' : 'InStock',
      rating: p.totalReviews ? { value: p.avgRating ?? 0, count: p.totalReviews } : undefined,
      url,
    });
  }

  // ── reviews (unchanged from earlier phase) ────────────────────────────────

  protected loadReviews(productId: number, page: number): void {
    this.reviewsLoading.set(true);
    this.api.getReviews(productId, page).pipe(catchError(() => of(null))).subscribe((data) => {
      if (data) {
        this.reviews.set(data.content);
        this.currentPage.set(data.pageable.pageNumber);
        this.totalPages.set(data.totalPages);
      }
      this.reviewsLoading.set(false);
    });
  }

  protected submitReview(productId: number): void {
    const userId = this.auth.userId();
    if (!userId) return;

    const rating = this.reviewRating();
    const editId = this.editingReviewId();

    if (editId) {
      this.reviewSubmitting.set(true);
      this.reviewError.set('');
      this.api.updateReview(productId, editId, { userId, rating, comment: this.reviewComment })
        .pipe(catchError((err) => {
          this.reviewError.set(err?.error?.message ?? 'Failed to update review.');
          this.reviewSubmitting.set(false);
          return of(null);
        }))
        .subscribe((updated) => {
          this.reviewSubmitting.set(false);
          if (!updated) return;
          this.reviews.update((list) => list.map((r) => r.reviewId === editId ? updated : r));
          this.cancelEdit();
          this.showReviewSuccess('Review updated.');
          this.loadRatingSummary(productId);
        });
    } else {
      if (!this.reviewOrderId.trim()) {
        this.reviewError.set('Order ID is required to submit a review.');
        return;
      }
      this.reviewSubmitting.set(true);
      this.reviewError.set('');
      this.api.submitReview(productId, {
        userId,
        orderId: this.reviewOrderId.trim(),
        rating,
        comment: this.reviewComment
      }).pipe(catchError((err) => {
        this.reviewError.set(err?.error?.message ?? 'Failed to submit review.');
        this.reviewSubmitting.set(false);
        return of(null);
      })).subscribe((created) => {
        this.reviewSubmitting.set(false);
        if (!created) return;
        this.reviews.update((list) => [created, ...list]);
        this.resetForm();
        this.showReviewSuccess('Review submitted!');
        this.loadRatingSummary(productId);
      });
    }
  }

  protected startEdit(review: ApiReview): void {
    this.editingReviewId.set(review.reviewId);
    this.reviewRating.set(review.rating);
    this.reviewComment = review.comment ?? '';
    this.reviewOrderId = '';
    this.reviewError.set('');
    this.reviewSuccess.set('');
  }

  protected cancelEdit(): void {
    this.editingReviewId.set(null);
    this.resetForm();
  }

  protected deleteReview(productId: number, reviewId: string): void {
    const userId = this.auth.userId();
    if (!userId) return;
    this.api.deleteReview(productId, reviewId, userId)
      .pipe(catchError(() => of(null)))
      .subscribe(() => {
        this.reviews.update((list) => list.filter((r) => r.reviewId !== reviewId));
        this.loadRatingSummary(productId);
      });
  }

  private resetForm(): void {
    this.reviewRating.set(5);
    this.reviewComment = '';
    this.reviewOrderId = '';
    this.reviewError.set('');
  }

  private showReviewSuccess(msg: string): void {
    this.reviewSuccess.set(msg);
    setTimeout(() => this.reviewSuccess.set(''), 3000);
  }

  // ── cart ──────────────────────────────────────────────────────────────────

  protected increaseQty(): void {
    const variant = this.selectedVariant();
    const variantMax = variant ? (this.stockCount() ?? Infinity) : Infinity;
    const productMax = this.stockStatus()?.stockQuantity ?? 99;
    const max = Math.min(variantMax, productMax);
    this.quantity.update((v) => Math.min(max, v + 1));
  }

  protected decreaseQty(): void {
    this.quantity.update((v) => Math.max(1, v - 1));
  }

  protected addToCart(p: ApiProduct): void {
    // Custom (made-to-order) line: always added to the LOCAL cart (the server
    // cart doesn't model measurements; loadApiCart preserves these across sync).
    if (this.customSelected()) {
      if (!this.customValid()) return;
      const measurements: Record<string, string> = {};
      for (const col of this.customColumns()) {
        const v = this.customValues()[col];
        if (v != null && String(v).trim() !== '') measurements[col] = String(v).trim();
      }
      const comments = this.customComments().trim();
      if (comments) measurements['comments'] = comments;
      const unitPrice = this.effectivePrice(p);
      // Unique size key so multiple custom lines of the same product stay distinct
      // for local cart tracking/qty/remove. Displayed as "Custom" (size not sent to the API).
      const sizeKey = `Custom-${Date.now()}-${Math.floor(Math.random() * 1e6)}`;
      this.store.addToCart(String(p.id), sizeKey, this.quantity(), {
        variantId: null,
        unitPrice,
        name: `${p.name} — Custom`,
        image: p.imageUrl,
        customMeasurements: JSON.stringify(measurements),
        customSurcharge: this.customSurchargeAmt(),
      });
      this.pixel.addToCart(p.id, p.name, unitPrice, this.quantity());
      this.showCartMessage('Added to cart');
      return;
    }

    const variant = this.selectedVariant();
    const userId = this.auth.userId();
    const variantId = variant?.id ?? null;
    // Variants are size-only — label by the chosen size, never the (legacy) variant name/colour.
    // In a fit, the label says so ("Drop Shoulder / M"), as the server's does: the
    // same size in the two fits are two lines in the cart.
    // With options of its own, those come first ("Black / Long / Drop Shoulder / M"),
    // and a product sold by colour alone is labelled by the colour.
    const chosenSize = this.selectedSize() ?? variant?.size ?? null;
    const sizeLabel = chosenSize ?? (variant?.optionLabel ? '' : 'One Size');
    const fitAndSize = variant?.fit ? [this.fitLabelOf(variant.fit), sizeLabel].filter(Boolean).join(' / ') : sizeLabel;
    // A couple product: "Black / Drop Shoulder / His L · Her M", as the server words it.
    const her = this.isCouple() ? this.herVariant() : null;
    const variantLabel = her
      ? [...this.shownOptions().map((o) => this.choiceName(o)), variant?.fit ? this.fitLabelOf(variant.fit) : '',
         `His ${chosenSize ?? ''} · Her ${her.size ?? ''}`].filter(Boolean).join(' / ')
      : [variant?.optionLabel, fitAndSize].filter(Boolean).join(' / ');
    const partnerVariantId = her?.id ?? null;

    this.pixel.addToCart(p.id, p.name, this.effectivePrice(p), this.quantity());

    if (!userId) {
      const unitPrice = this.effectivePrice(p);
      // How many there are of this choice: the size's stock (a couple: the fewer of his and hers).
      const sizeStocks = [variant?.stockQuantity, her?.stockQuantity].filter((n): n is number => n != null);
      const stock = sizeStocks.length ? Math.min(...sizeStocks) : (this.stockStatus()?.stockQuantity ?? p.stockQuantity ?? null);
      const added = this.store.addToCart(String(p.id), variantLabel, this.quantity(), {
        variantId,
        partnerVariantId,
        unitPrice,
        name: variant ? `${p.name} — ${variantLabel}` : p.name,
        // The picture of the colour chosen, when it has one.
        image: (variant?.optionLabel ? this.images()[0]?.url : null) ?? p.imageUrl,
        stock,
      });
      if (added) {
        this.showCartMessage('Added to cart');
      } else {
        // The last ones are already in the cart: say so rather than "Added".
        this.showCartMessage(!stock || stock <= 0 ? 'Sorry, this is sold out.'
          : stock === 1 ? "Only 1 left, and it's already in your cart."
          : `Only ${stock} left, and all of them are already in your cart.`, true);
      }
      return;
    }
    this.api.addToCart(userId, {
      userId,
      productId: String(p.id),
      variantId,
      partnerVariantId,
      quantity: this.quantity(),
      deliveryInstructions: null
    }).subscribe({
      next: (item) => {
        this.store.syncApiCartItem(item);
        this.showCartMessage('Added to cart');
      },
      error: (err) => {
        this.showCartMessage(this.extractError(err), true);
      }
    });
  }

  private extractError(err: unknown): string {
    const message = (err as { error?: { message?: string } })?.error?.message;
    return message?.trim() ? message : 'Could not add to cart. Please try again.';
  }

  private showCartMessage(msg: string, isError = false): void {
    this.cartMessageError.set(isError);
    this.cartMessage.set(msg);
    setTimeout(() => this.cartMessage.set(''), 2500);
  }

  /** Template helper — converts number to string */
  protected toStr(id: number | string): string { return String(id); }
}
