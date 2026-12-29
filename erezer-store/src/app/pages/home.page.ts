import { isPlatformBrowser, NgTemplateOutlet } from '@angular/common';
import { PixelService } from '../core/pixel.service';
import { Component, computed, effect, inject, OnDestroy, OnInit, PLATFORM_ID, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { catchError, of } from 'rxjs';
import { ApiService } from '../core/api.service';
import { ApiBanner, ApiBannerSlot, ApiHomeSection, ApiBrandStory, ApiSocialLink, ApiCategory, ApiHighlight, ApiMarquee, ApiProduct, HOME_SECTIONS, HomeSectionKey } from '../core/api.models';
import { SettingsStore } from '../core/store/settings.store';
import { ProductCardComponent } from '../components/shared/product-card.component';
import { FlashSaleWidgetComponent } from '../components/shared/flash-sale-widget.component';
import { BundleWidgetComponent } from '../components/shared/bundle-widget.component';
import { RecentlyViewedComponent } from '../components/shared/recently-viewed.component';
import { TranslatePipe } from '../core/i18n/translate.pipe';
import { EcommerceStore } from '../core/store/ecommerce.store';
import { RevealDirective } from '../core/reveal.directive';
import { CountUpDirective } from '../core/count-up.directive';

import { ListImageDirective } from '../core/list-image.directive';
@Component({
  standalone: true,
  imports: [ListImageDirective, RouterLink, ProductCardComponent, FlashSaleWidgetComponent, BundleWidgetComponent, FormsModule, RecentlyViewedComponent, TranslatePipe, RevealDirective, CountUpDirective, NgTemplateOutlet],
  template: `
    <!-- ── Cinematic hero ──────────────────────────────────────────────────── -->
    <!-- On a phone the wide photo is shown whole, across the top, with the
         words under it instead of over it (styles.css, "Home hero on a phone"). -->
    <section class="relative hero-full-bleed full-bleed mb-16 h-[88svh] min-h-[34rem] overflow-hidden md:h-[min(88svh,72vw)] bg-black" data-testid="hero">
      <div class="hero-stage absolute inset-0" [style.--hero-ratio]="heroRatio()" data-testid="hero-stage">
      <!-- Slides: crossfade + Ken Burns, with a parallax layer -->
      <!-- The first slide downloads on its own so it appears as early as possible;
           the rest follow once it is on screen, instead of racing it for bandwidth. -->
      @for (banner of displayBanners(); track banner.id; let i = $index) {
        @if (i === 0 || laterSlidesReady()) {
          <div class="absolute inset-0 transition-opacity duration-[1200ms] ease-out"
            [class.opacity-100]="activeBanner() === i"
            [class.opacity-0]="activeBanner() !== i">
            <div class="hero-parallax absolute -inset-y-[8%] inset-x-0 will-change-transform"
              [style.transform]="'translate3d(0,' + parallax() + 'px,0)'">
              @if (banner.image) {
                <!-- A phone gets the banner's own upright picture when the shop
                     added one, filling the screen; otherwise the wide picture,
                     whole, across the top. The browser picks, and only downloads
                     the one it shows. -->
                <picture class="block h-full w-full">
                  @if (banner.mobileImage) {
                    <source media="(max-width: 639px)" [attr.srcset]="banner.mobileImage" />
                  }
                  <img [src]="banner.image" [alt]="banner.title"
                    [attr.fetchpriority]="i === 0 ? 'high' : null"
                    [attr.loading]="i === 0 ? 'eager' : 'lazy'" decoding="async"
                    (load)="onHeroLoad($event, i, banner.id)" data-testid="hero-image"
                    (error)="i === 0 ? laterSlidesReady.set(true) : null"
                    class="hero-kenburns h-full w-full object-cover" [class.hero-phone-picture]="!!banner.mobileImage" />
                </picture>
              }
            </div>
          </div>
        }
      }

      <!-- Scrims for legible overlaid text -->
      <div class="hero-scrim pointer-events-none absolute inset-0 bg-gradient-to-t from-black/80 via-black/35 to-black/10"></div>
      <div class="hero-scrim pointer-events-none absolute inset-0 bg-gradient-to-r from-black/40 to-transparent"></div>
      </div>

      <!-- Text overlay — re-created on slide change so the animations re-run -->
      <div class="hero-words absolute inset-0 flex items-end" data-testid="hero-words">
        <div class="mx-auto w-full max-w-7xl px-6 pb-20 sm:px-8">
          @for (b of activeBannerList(); track b.id) {
            <p class="hero-fade text-xs font-semibold uppercase tracking-[0.35em] text-white/80" style="animation-delay:.1s">
              {{ b.label }}
            </p>
            <h1 class="mt-4 max-w-4xl text-4xl font-semibold leading-[1.06] tracking-tight text-white sm:text-6xl md:text-7xl">
              @for (word of splitWords(b.title); track $index) {
                <span class="hero-word-mask mr-[0.22em]"><span class="hero-word"
                  [style.animation-delay]="(0.15 + $index * 0.07) + 's'">{{ word }}</span></span>
              }
            </h1>
            <p class="hero-fade mt-5 max-w-xl text-base text-white/85 sm:text-lg" style="animation-delay:.55s">
              {{ b.description }}
            </p>
            <div class="hero-fade mt-8 flex flex-wrap items-center gap-3" style="animation-delay:.7s">
              <!-- Primary CTA comes from the banner when the admin set one,
                   otherwise the standing shop link. -->
              @if (b.ctaLabel && b.ctaLink) {
                <a [href]="b.ctaLink" (click)="onBandLink($event, b.ctaLink)" class="rounded-full bg-white px-6 py-3 text-sm font-semibold text-black transition hover:bg-white/90">
                  {{ b.ctaLabel }}
                </a>
              } @else {
                <a routerLink="/shop" class="rounded-full bg-white px-6 py-3 text-sm font-semibold text-black transition hover:bg-white/90">
                  Shop the collection
                </a>
              }
              <a routerLink="/custom-design" class="rounded-full border border-white/50 px-6 py-3 text-sm font-medium text-white backdrop-blur-sm transition hover:bg-white/10">
                Custom design
              </a>
            </div>
          }
        </div>
      </div>

      <!-- Dots: one per banner, and none when there is only one to show -->
      <div class="absolute bottom-6 left-1/2 flex -translate-x-1/2 gap-2" data-testid="hero-dots">
        @for (banner of (displayBanners().length > 1 ? displayBanners() : []); track banner.id; let i = $index) {
          <button type="button"
            class="h-2 rounded-full transition-all duration-300"
            [class.w-8]="activeBanner() === i"
            [class.bg-white]="activeBanner() === i"
            [class.w-2]="activeBanner() !== i"
            [class.bg-white/50]="activeBanner() !== i"
            (click)="showBanner(i)"
            [attr.aria-label]="'Go to banner ' + (i + 1)"></button>
        }
      </div>

      <!-- Scroll cue -->
      @if (!scrolled()) {
        <div class="scroll-cue absolute bottom-5 right-6 hidden flex-col items-center gap-1 text-white/80 sm:flex">
          <span class="text-[10px] uppercase tracking-[0.3em]">Scroll</span>
          <svg xmlns="http://www.w3.org/2000/svg" class="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5">
            <path stroke-linecap="round" stroke-linejoin="round" d="M19.5 8.25l-7.5 7.5-7.5-7.5" />
          </svg>
        </div>
      }
    </section>

    <!-- Shared highlight icon set -->
    <ng-template #highlightIcon let-icon>
      @switch (icon) {
        @case ('star') {
          <svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor"><path d="M12 17.27l5.18 3.04-1.37-5.88 4.56-3.95-6.01-.51L12 4.5l-2.36 5.47-6.01.51 4.56 3.95-1.37 5.88z"/></svg>
        }
        @case ('truck') {
          <svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.6"><path stroke-linecap="round" stroke-linejoin="round" d="M8.25 18.75a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 00-3 0m3 0h6m-9 0H3.375a1.125 1.125 0 01-1.125-1.125V14.25m17.25 4.5a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 00-3 0m3 0h1.125c.621 0 1.129-.504 1.09-1.124a17.902 17.902 0 00-3.213-9.193 2.056 2.056 0 00-1.66-.84H14.25M16.5 18.75h-6V5.25A1.125 1.125 0 009.375 4.125H4.5"/></svg>
        }
        @case ('refresh') {
          <svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.6"><path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992V4.356M3.985 19.644v-4.992h4.992m-9.336-2.298A8.25 8.25 0 016.34 4.34m-2.32 8.32A8.25 8.25 0 0017.66 19.66M19.98 11.34A8.25 8.25 0 006.34 4.34"/></svg>
        }
        @case ('shield') {
          <svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.6"><path stroke-linecap="round" stroke-linejoin="round" d="M9 12.75L11.25 15 15 9.75M21 12c0 5.25-3.6 8.25-8.4 9.6a1.2 1.2 0 01-.6 0C7.2 20.25 3.6 17.25 3.6 12V6.3a1.2 1.2 0 01.75-1.11l7.2-2.7a1.2 1.2 0 01.9 0l7.2 2.7A1.2 1.2 0 0121 6.3z"/></svg>
        }
        @default {
          <svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor"><path d="M12 17.27l5.18 3.04-1.37-5.88 4.56-3.95-6.01-.51L12 4.5l-2.36 5.47-6.01.51 4.56 3.95-1.37 5.88z"/></svg>
        }
      }
    </ng-template>

    <!-- ── Everything below the top banner, in the order the shop's admin chose ──
         (Admin → Home page layout). A section switched off there is simply not
         in the list. Nothing is drawn until the layout is known, so a section
         the shop turned off never flashes up first. -->
    @for (key of sections(); track key) {
      @switch (key) {
        @case ('SPLIT_BAND') {
          <!-- ── Split band: two full-height category panels ─────────────────────── -->
          <!-- Renders nothing until an admin fills SPLIT_LEFT / SPLIT_RIGHT. -->
          @if (hasSplitBand()) {
            <section class="home-section home-gap relative reveal-band full-bleed mb-16" appReveal>
              <div class="grid md:grid-cols-2">
                @for (panel of [splitLeft(), splitRight()]; track $index) {
                  @if (panel) {
                    <a [href]="panel.ctaLink || '/shop'" (click)="onBandLink($event, panel.ctaLink || '/shop')"
                      class="group relative block h-[70svh] min-h-[26rem] overflow-hidden bg-neutral-900 md:h-[min(70svh,56vw)]">
                      <img [src]="panel.imageUrl" [alt]="panel.promotionTitle || ''"
                        class="h-full w-full object-cover transition-transform duration-[1200ms] ease-out group-hover:scale-105" />
                      <span class="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/70 via-black/20 to-black/10"></span>
                      <span class="absolute inset-0 flex flex-col items-center justify-center px-6 text-center">
                        @if (panel.promotionTitle) {
                          <span class="text-3xl font-semibold uppercase leading-tight tracking-[0.12em] text-white drop-shadow sm:text-5xl">
                            {{ panel.promotionTitle }}
                          </span>
                        }
                        @if (panel.promotionDetails) {
                          <span class="mt-3 max-w-sm text-sm text-white/80">{{ panel.promotionDetails }}</span>
                        }
                        @if (panel.ctaLabel) {
                          <span class="mt-8 rounded-full border border-white/70 px-7 py-3 text-xs font-semibold uppercase tracking-[0.18em] text-white backdrop-blur-sm transition group-hover:bg-white group-hover:text-black">
                            {{ panel.ctaLabel }}
                          </span>
                        }
                      </span>
                    </a>
                  } @else {
                    <!-- Only one half configured: keep the layout balanced. -->
                    <div class="hidden bg-neutral-100 md:block dark:bg-neutral-900"></div>
                  }
                }
              </div>
            </section>
          }
        }

        @case ('TILE_GRID') {
          <!-- ── Category tile grid (2x2) ─────────────────────────────────────────── -->
          @if (gridTiles().length) {
            <section class="home-section home-gap relative reveal-band full-bleed mb-16" appReveal>
              <div class="grid grid-cols-2">
                @for (tile of gridTiles(); track tile.id) {
                  <a [href]="tile.ctaLink || '/shop'" (click)="onBandLink($event, tile.ctaLink || '/shop')"
                    class="group relative block h-[26svh] min-h-[11rem] overflow-hidden bg-neutral-900 sm:h-[min(42svh,36vw)] sm:min-h-[16rem]">
                    <img [src]="tile.imageUrl" [alt]="tile.promotionTitle || ''"
                      class="h-full w-full object-cover transition-transform duration-[1200ms] ease-out group-hover:scale-105" />
                    <span class="pointer-events-none absolute inset-0 bg-black/15 transition group-hover:bg-black/30"></span>
                    <span class="absolute inset-0 flex items-center justify-center">
                      <span class="rounded-full border border-white/80 bg-black/20 px-3 py-2 text-center text-[10px] font-semibold uppercase tracking-[0.12em] text-white sm:px-7 sm:py-3 sm:text-xs sm:tracking-[0.18em] backdrop-blur-sm transition group-hover:bg-white group-hover:text-black">
                        {{ tile.ctaLabel || tile.promotionTitle }}
                      </span>
                    </span>
                  </a>
                }
              </div>
            </section>
          }
        }

        @case ('CUSTOM_DESIGN_PROMO') {
          <!-- ── Custom-design promo: flat panel + full-bleed photo ───────────────── -->
          @if (customPromo(); as promo) {
            <section class="home-section home-gap relative reveal-band full-bleed mb-16" appReveal>
              <div class="grid items-stretch md:grid-cols-2">
                <div class="flex flex-col justify-center bg-neutral-100 px-8 py-16 sm:px-14 dark:bg-neutral-900">
                  <h2 class="text-3xl font-semibold uppercase leading-tight tracking-tight sm:text-4xl">
                    {{ promo.promotionTitle || 'Customize your apparel, your way.' }}
                  </h2>
                  <p class="app-muted mt-5 max-w-md text-sm leading-relaxed sm:text-base">
                    {{ promo.promotionDetails || 'Design your own t-shirts, hoodies and more in our online studio — no minimum order, even a single piece.' }}
                  </p>
                  <a [href]="promo.ctaLink || '/custom-design'" (click)="onBandLink($event, promo.ctaLink || '/custom-design')"
                    class="mt-8 inline-flex w-fit items-center rounded-full bg-neutral-900 px-8 py-3.5 text-xs font-semibold uppercase tracking-[0.18em] text-white transition hover:bg-neutral-700 dark:bg-white dark:text-black dark:hover:bg-white/90">
                    {{ promo.ctaLabel || 'Try it now' }}
                  </a>
                </div>
                <div class="relative h-[46svh] min-h-[20rem] overflow-hidden md:h-auto">
                  <img [src]="promo.imageUrl" [alt]="promo.promotionTitle || ''"
                    class="h-full w-full object-cover" />
                </div>
              </div>
            </section>
          }
        }

        @case ('FLASH_SALE') {
          <!-- ── Flash sale promo (time-boxed; self-hides when none active) ───────── -->
          <div class="home-section home-gap mb-16" appReveal>
            <app-flash-sale-widget />
          </div>
        }

        @case ('FEATURED_BUNDLE') {
          <!-- ── Featured bundle promo (self-hides when none featured) ────────────── -->
          <div class="home-section home-gap mb-16" appReveal>
            <app-bundle-widget />
          </div>
        }

        @case ('SHOP_BY_CATEGORY') {
          <!-- ── Shop by category (lookbook) ─────────────────────────────────────── -->
          @if (collectionTiles().length > 0) {
            <!-- Full-bleed: escapes the app shell's 1280px column so the collection
                 tiles use the whole screen. Keeps the site's normal gutters so the
                 cards do not butt against the viewport edge. -->
            <section class="home-section home-gap relative  full-bleed mb-16">
              <div class="mb-6 flex items-end justify-between px-4 sm:px-6 lg:px-8" appReveal>
                <div>
                  <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">Collections</p>
                  <h2 class="app-section-title mt-2 text-2xl">Shop by category</h2>
                </div>
                <a routerLink="/categories" class="text-sm font-medium underline underline-offset-4">Browse all</a>
              </div>

              <!-- No gap and square corners: the tiles butt together into one
                   continuous band, edge to edge across the viewport. -->
              <div class="grid grid-cols-2 lg:grid-cols-3">
                @for (tile of collectionTiles(); track tile.name; let i = $index) {
                  <!-- Portrait aspect on small screens. On desktop the tiles are
                       ~630px wide, where an aspect ratio makes the height swing
                       wildly with viewport width, so fix the height and let the
                       image crop to fill. -->
                  <!-- Straight to the category's own page when it has a slug; the
                       filtered shop is the fallback for a category created before
                       slugs existed. -->
                  <a [routerLink]="tile.slug ? ['/', tile.slug] : ['/shop']"
                    [queryParams]="tile.slug ? {} : (tile.id ? { category: tile.id } : {})"
                    class="group relative block aspect-[4/5] overflow-hidden lg:aspect-auto lg:h-[36rem] xl:h-[42rem]" [appReveal]="i">
                    <!-- A category with no picture of its own gets a plain tile,
                         not somebody else's photo. -->
                    @if (tile.image) {
                      <img [listImg]="tile.image" [alt]="tile.name" data-testid="category-tile-image"
                        class="h-full w-full object-cover transition-transform duration-[900ms] ease-out group-hover:scale-110" />
                    } @else {
                      <div class="h-full w-full bg-gradient-to-br from-neutral-600 to-neutral-900 ring-1 ring-inset ring-white/10" data-testid="category-tile-plain"></div>
                    }
                    <div class="absolute inset-0 bg-gradient-to-t from-black/75 via-black/15 to-transparent"></div>
                    <div class="absolute inset-x-0 bottom-0 p-3 sm:p-6">
                      <p class="text-[9px] font-medium uppercase tracking-[0.18em] text-white/70 sm:text-[11px] sm:tracking-[0.22em]">Collection</p>
                      <h3 class="mt-0.5 text-base font-semibold leading-tight tracking-tight text-white sm:mt-1 sm:text-2xl">{{ tile.name }}</h3>
                      <span class="mt-1.5 inline-flex items-center gap-1.5 text-xs font-medium text-white sm:mt-3 sm:text-sm">
                        Shop now
                        <svg xmlns="http://www.w3.org/2000/svg" class="h-4 w-4 transition-transform duration-300 group-hover:translate-x-1"
                          fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8">
                          <path stroke-linecap="round" stroke-linejoin="round" d="M13.5 4.5L21 12m0 0l-7.5 7.5M21 12H3" />
                        </svg>
                      </span>
                    </div>
                  </a>
                }
              </div>
            </section>
          }
        }

        @case ('HIGHLIGHTS') {
          <!-- ── Highlights (admin-managed) ──────────────────────────────────────── -->
          <!-- Full-bleed too, so it lines up with the collection tiles above rather
               than stepping back into the narrower column. -->
          <section class="home-section home-gap relative  full-bleed mb-14 px-4 sm:px-6 lg:px-8">
            <div class="card-grid-flush grid grid-cols-2 lg:grid-cols-4">
            @if (adminHighlights().length > 0) {
              @for (item of adminHighlights(); track $index; let i = $index) {
                <article class="app-card p-3 transition duration-300 hover:-translate-y-0.5 hover:shadow-lg hover:shadow-black/5 sm:p-6" [appReveal]="i">
                  <div class="mb-2 inline-flex h-7 w-7 items-center justify-center rounded-full bg-neutral-900 text-white dark:bg-white dark:text-black sm:mb-4 sm:h-11 sm:w-11 [&>svg]:h-3.5 [&>svg]:w-3.5 sm:[&>svg]:h-5 sm:[&>svg]:w-5">
                    <ng-container [ngTemplateOutlet]="highlightIcon" [ngTemplateOutletContext]="{ $implicit: item.icon }" />
                  </div>
                  <p class="text-base font-semibold leading-tight tracking-tight sm:text-3xl sm:leading-9">{{ item.value }}</p>
                  <p class="mt-1 text-[9px] font-semibold uppercase leading-tight tracking-[0.1em] text-neutral-500 dark:text-neutral-400 sm:mt-2 sm:text-xs sm:leading-4 sm:tracking-[0.16em]">{{ item.label }}</p>
                  <p class="mt-0.5 text-[11px] leading-snug text-neutral-600 dark:text-neutral-400 sm:mt-1 sm:text-sm sm:leading-5">{{ item.description }}</p>
                </article>
              }
            } @else {
              @for (item of highlights; track item.label; let i = $index) {
                <article class="app-card p-3 transition duration-300 hover:-translate-y-0.5 hover:shadow-lg hover:shadow-black/5 sm:p-6" [appReveal]="i">
                  <div class="mb-2 inline-flex h-7 w-7 items-center justify-center rounded-full bg-neutral-900 text-white dark:bg-white dark:text-black sm:mb-4 sm:h-11 sm:w-11 [&>svg]:h-3.5 [&>svg]:w-3.5 sm:[&>svg]:h-5 sm:[&>svg]:w-5">
                    <ng-container [ngTemplateOutlet]="highlightIcon" [ngTemplateOutletContext]="{ $implicit: item.icon }" />
                  </div>
                  <p class="text-base font-semibold leading-tight tracking-tight sm:text-3xl sm:leading-9">
                    <span>{{ item.prefix }}</span><span [appCountUp]="item.target" [decimals]="item.decimals">0</span><span class="text-xs font-medium text-neutral-500 dark:text-neutral-400 sm:text-lg">{{ item.suffix }}</span>
                  </p>
                  <p class="mt-1 text-[9px] font-semibold uppercase leading-tight tracking-[0.1em] text-neutral-500 dark:text-neutral-400 sm:mt-2 sm:text-xs sm:leading-4 sm:tracking-[0.16em]">{{ item.label }}</p>
                  <p class="mt-0.5 text-[11px] leading-snug text-neutral-600 dark:text-neutral-400 sm:mt-1 sm:text-sm sm:leading-5">{{ item.description }}</p>
                </article>
              }
            }
            </div>
          </section>
        }

        @case ('NEW_ARRIVALS') {
          <!-- ── New arrivals (admin-managed) ────────────────────────────────────── -->
          @if (newArrivalProducts().length > 0) {
            <!-- Full-bleed like the bands above; keeps the site's gutters so the
                 product cards do not sit flush against the viewport edge. -->
            <section class="home-section home-gap relative  full-bleed mb-14 space-y-6 px-4 sm:px-6 lg:px-8">
              <div class="flex items-end justify-between" appReveal>
                <div>
                  <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">Just dropped</p>
                  <h2 class="app-section-title mt-2 text-2xl">New arrivals</h2>
                </div>
                <a routerLink="/shop" class="text-sm font-medium underline underline-offset-4">View all products</a>
              </div>
              <div class="card-grid-flush grid grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 2xl:grid-cols-5">
                @for (product of newArrivalProducts(); track product.id; let i = $index) {
                  <app-product-card [product]="toStoreProduct(product)" [appReveal]="i" />
                }
              </div>
            </section>
          }
        }

        @case ('FEATURED_PRODUCTS') {
          <!-- ── Featured products ───────────────────────────────────────────────── -->
          <section class="home-section home-gap home-featured relative  full-bleed space-y-6 px-4 sm:px-6 lg:px-8">
            <div class="flex items-end justify-between" appReveal>
              <h2 class="app-section-title text-2xl">Featured products</h2>
              <a routerLink="/shop" class="text-sm font-medium underline underline-offset-4">View all products</a>
            </div>

            @if (loading()) {
              <p class="app-muted">Loading products…</p>
            } @else {
              <div class="card-grid-flush grid grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 2xl:grid-cols-5">
                @for (product of featuredApiProducts(); track product.id; let i = $index) {
                  <app-product-card [product]="toStoreProduct(product)" [appReveal]="i" />
                } @empty {
                  @for (product of fallbackFeatured(); track product.id; let i = $index) {
                    <app-product-card [product]="product" [appReveal]="i" />
                  }
                }
              </div>
            }
          </section>
        }

        @case ('CATEGORY_COLLECTIONS') {
          <!-- ── Admin-promoted category bands (e.g. Erezer Pink) ────────────────── -->
          <!-- One per category the admin flagged "show on home". Rendered from the
               same /app/home payload, so no extra request per section. -->
          @for (section of homeSections(); track section.categoryId) {
            <section class="home-section home-gap home-band relative full-bleed mb-14 space-y-6 px-4 sm:px-6 lg:px-8">
              <div class="flex items-end justify-between" appReveal>
                <div>
                  <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">Collection</p>
                  <h2 class="mt-2 text-2xl font-semibold tracking-[-0.02em]">{{ section.name }}</h2>
                </div>
                @if (section.slug) {
                  <a [routerLink]="['/', section.slug]" class="text-sm font-medium underline underline-offset-4">View all</a>
                }
              </div>
              <div class="card-grid-flush grid grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 2xl:grid-cols-5">
                @for (product of section.products; track product.id; let i = $index) {
                  <app-product-card [product]="toStoreProduct(product)" [appReveal]="i" />
                }
              </div>
            </section>
          }
        }

        @case ('MARQUEE') {
          <!-- ── Marquee trust strip (admin-managed) ─────────────────────────────── -->
          @if (marquee().items.length > 0) {
            <section class="home-section relative marquee-mask full-bleed my-16 overflow-hidden bg-gradient-to-r from-neutral-950 via-neutral-800 to-neutral-950 py-4">
              <!-- soft edge fades -->
              <div class="pointer-events-none absolute inset-y-0 left-0 z-10 w-24 bg-gradient-to-r from-neutral-950 to-transparent"></div>
              <div class="pointer-events-none absolute inset-y-0 right-0 z-10 w-24 bg-gradient-to-l from-neutral-950 to-transparent"></div>
              <div class="marquee-track">
                @for (loop of marqueeLoop; track loop) {
                  @for (item of marquee().items; track $index) {
                    <span class="mx-8 inline-flex items-center gap-7 text-sm font-semibold uppercase tracking-[0.22em] text-white/90">
                      {{ item }}
                      <svg xmlns="http://www.w3.org/2000/svg" class="h-3.5 w-3.5 text-amber-300/80" viewBox="0 0 24 24" fill="currentColor">
                        <path d="M12 0l2.4 9.6L24 12l-9.6 2.4L12 24l-2.4-9.6L0 12l9.6-2.4z"/>
                      </svg>
                    </span>
                  }
                }
              </div>
            </section>
          }
        }

        @case ('RECENTLY_VIEWED') {
          <!-- ── Recently viewed (Phase 8) ───────────────────────────────────────── -->
          <section class="home-section mt-14" appReveal>
            <app-recently-viewed [limit]="6" />
          </section>
        }

        @case ('OUR_STORY') {
          <!-- ── Brand story + lookbook gallery (admin-managed) ──────────────────── -->
          @if (brandStory(); as bs) {
            <!-- Editorial split: copy breathes on the left with generous padding,
                 the mosaic runs off the right edge of the screen. The asymmetry is
                 the point - a symmetric 50/50 with a uniform grid read as a form,
                 not a lookbook. -->
            <section class="home-section relative  full-bleed mt-16 overflow-hidden">
              <div class="grid items-center gap-12 lg:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)] lg:gap-0">
                <div class="px-6 py-4 sm:px-10 lg:py-20 lg:pl-16 lg:pr-12 xl:pl-28" appReveal>
                  @if (bs.eyebrow) {
                    <p class="flex items-center gap-3 text-xs font-semibold uppercase tracking-[0.32em] text-neutral-500 dark:text-neutral-400">
                      <span class="h-px w-10 bg-neutral-400 dark:bg-neutral-600"></span>
                      {{ bs.eyebrow }}
                    </p>
                  }
                  <h2 class="mt-5 max-w-xl text-4xl font-semibold leading-[1.08] tracking-[-0.02em] md:text-5xl xl:text-[3.5rem]">{{ bs.heading }}</h2>
                  <p class="mt-6 max-w-lg whitespace-pre-line text-base leading-relaxed text-neutral-600 dark:text-neutral-300">{{ bs.body }}</p>
                  <div class="mt-9 flex flex-wrap items-center gap-5">
                    @if (bs.ctaLabel) {
                      @if (isInternal(bs.ctaLink)) {
                        <a [routerLink]="bs.ctaLink" class="btn-primary">{{ bs.ctaLabel }}</a>
                      } @else {
                        <a [href]="bs.ctaLink" class="btn-primary">{{ bs.ctaLabel }}</a>
                      }
                    }
                    <!-- Every social account the shop listed (Settings → Our story), each with
                         its network's mark; a link to anywhere else gets a plain link mark. -->
                    @for (social of socialsOf(bs); track $index) {
                      <a [href]="social.url || null" [attr.target]="social.url ? '_blank' : null" rel="noopener"
                        class="group inline-flex items-center gap-2 text-sm font-medium text-neutral-500 transition hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-neutral-100">
                        <svg xmlns="http://www.w3.org/2000/svg" class="h-4 w-4" fill="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                          @switch (networkOf(social.url)) {
                            @case ('instagram') {
                              <path d="M12 2.2c3.2 0 3.6 0 4.85.07 1.17.05 1.8.25 2.23.42.56.22.96.48 1.38.9.42.42.68.82.9 1.38.17.42.37 1.06.42 2.23.06 1.27.07 1.65.07 4.85s0 3.58-.07 4.85c-.05 1.17-.25 1.8-.42 2.23-.22.56-.48.96-.9 1.38-.42.42-.82.68-1.38.9-.42.17-1.06.37-2.23.42-1.27.06-1.65.07-4.85.07s-3.58 0-4.85-.07c-1.17-.05-1.8-.25-2.23-.42a3.8 3.8 0 01-1.38-.9 3.8 3.8 0 01-.9-1.38c-.17-.42-.37-1.06-.42-2.23C2.21 15.58 2.2 15.2 2.2 12s0-3.58.07-4.85c.05-1.17.25-1.8.42-2.23.22-.56.48-.96.9-1.38.42-.42.82-.68 1.38-.9.42-.17 1.06-.37 2.23-.42C8.42 2.21 8.8 2.2 12 2.2zm0 3.04A6.76 6.76 0 1018.76 12 6.76 6.76 0 0012 5.24zm0 11.15A4.39 4.39 0 1116.39 12 4.39 4.39 0 0112 16.39zm6.96-11.45a1.58 1.58 0 11-1.58-1.58 1.58 1.58 0 011.58 1.58z"/>
                            }
                            @case ('facebook') {
                              <path d="M24 12.07C24 5.4 18.63 0 12 0S0 5.4 0 12.07C0 18.1 4.39 23.1 10.13 24v-8.44H7.08v-3.49h3.05V9.41c0-3.02 1.79-4.69 4.53-4.69 1.31 0 2.68.24 2.68.24v2.97h-1.51c-1.49 0-1.96.93-1.96 1.89v2.26h3.33l-.53 3.49h-2.8V24C19.61 23.1 24 18.1 24 12.07z"/>
                            }
                            @case ('tiktok') {
                              <path d="M19.59 6.69a4.83 4.83 0 01-3.77-4.25V2h-3.45v13.67a2.89 2.89 0 01-5.2 1.74 2.89 2.89 0 012.31-4.64 2.93 2.93 0 01.88.13V9.4a6.84 6.84 0 00-1-.05A6.33 6.33 0 005 20.1a6.34 6.34 0 0010.86-4.43v-7a8.16 8.16 0 004.77 1.52v-3.4a4.85 4.85 0 01-1-.1z"/>
                            }
                            @case ('youtube') {
                              <path d="M23.5 6.19a3.02 3.02 0 00-2.12-2.14C19.5 3.55 12 3.55 12 3.55s-7.5 0-9.38.5A3.02 3.02 0 00.5 6.19C0 8.07 0 12 0 12s0 3.93.5 5.81a3.02 3.02 0 002.12 2.14c1.88.5 9.38.5 9.38.5s7.5 0 9.38-.5a3.02 3.02 0 002.12-2.14C24 15.93 24 12 24 12s0-3.93-.5-5.81zM9.55 15.57V8.43L15.82 12l-6.27 3.57z"/>
                            }
                            @case ('x') {
                              <path d="M18.9 1.15h3.68l-8.04 9.19L24 22.85h-7.41l-5.8-7.58-6.64 7.58H.47l8.6-9.83L0 1.15h7.6l5.24 6.93 6.06-6.93zm-1.29 19.5h2.04L6.49 3.24H4.3l13.31 17.41z"/>
                            }
                            @default {
                              <path fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"
                                d="M13.19 8.69a4.5 4.5 0 011.24 7.24l-4.5 4.5a4.5 4.5 0 01-6.36-6.36l1.76-1.76m13.35-.62l1.76-1.76a4.5 4.5 0 00-6.36-6.36l-4.5 4.5a4.5 4.5 0 001.24 7.24"/>
                            }
                          }
                        </svg>
                        <span class="underline-offset-4 group-hover:underline">{{ social.handle }}</span>
                      </a>
                    }
                  </div>
                </div>

                <!-- Mosaic: the first image takes a 2x2 block so the grid has a focal
                     point instead of six equal squares. -->
                <div class="grid grid-cols-3 grid-rows-3 lg:h-[38rem]">
                  @for (img of gallerySlots(); track $index) {
                    <a routerLink="/shop"
                      class="group relative block aspect-square overflow-hidden lg:aspect-auto"
                      [class.col-span-2]="$index === 0"
                      [class.row-span-2]="$index === 0"
                      [appReveal]="$index">
                      <img [src]="img" alt="Erezer lookbook"
                        class="h-full w-full object-cover transition-all duration-[900ms] ease-out group-hover:scale-[1.07]"
                        [class.opacity-0]="isSwapping($index)" [class.scale-105]="isSwapping($index)" />
                      <div class="pointer-events-none absolute inset-0 bg-black/0 transition-colors duration-300 group-hover:bg-black/25"></div>
                      <span class="pointer-events-none absolute inset-x-0 bottom-0 flex translate-y-2 items-center gap-1.5 p-4 text-xs font-semibold uppercase tracking-[0.18em] text-white opacity-0 transition-all duration-300 group-hover:translate-y-0 group-hover:opacity-100">
                        Shop
                        <svg xmlns="http://www.w3.org/2000/svg" class="h-3.5 w-3.5" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2">
                          <path stroke-linecap="round" stroke-linejoin="round" d="M13.5 4.5L21 12m0 0l-7.5 7.5M21 12H3" />
                        </svg>
                      </span>
                    </a>
                  }
                </div>
              </div>
            </section>
          }
        }

        @case ('NEWSLETTER') {
          <!-- ── Newsletter ──────────────────────────────────────────────────────── -->
          <!-- Full-bleed and square-cornered so it reads as a band rather than a
               floating card sitting in a narrower column. -->
          <section class="home-section relative app-card full-bleed mt-14 grid gap-6 rounded-none border-x-0 p-8 md:grid-cols-2 md:items-center md:p-10 lg:px-12" appReveal>
            <div>
              <p class="text-xs font-semibold uppercase tracking-[0.28em] text-neutral-500 dark:text-neutral-400">
                {{ 'home.newsletter.eyebrow' | t }}
              </p>
              <h2 class="mt-3 text-3xl font-semibold tracking-tight">{{ 'home.newsletter.headline' | t }}</h2>
              <p class="mt-3 max-w-xl text-neutral-600 dark:text-neutral-300">
                {{ 'home.newsletter.copy' | t }}
              </p>
            </div>
            <div class="flex flex-col gap-3 sm:flex-row sm:items-center">
              <input
                type="email"
                [placeholder]="'home.newsletter.email_placeholder' | t"
                [(ngModel)]="newsletterEmail"
                [ngModelOptions]="{ standalone: true }"
                [disabled]="newsletterDone()"
                class="w-full rounded-full border border-neutral-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-neutral-500 disabled:opacity-50 dark:border-neutral-700 dark:bg-neutral-900 dark:focus:border-neutral-500"
              />
              <button
                type="button"
                class="btn-primary"
                [disabled]="newsletterSubmitting() || newsletterDone() || !newsletterEmail.trim()"
                (click)="subscribeNewsletter()">
                {{ newsletterDone() ? ('home.newsletter.cta_done' | t) : newsletterSubmitting() ? ('home.newsletter.cta_busy' | t) : ('home.newsletter.cta' | t) }}
              </button>
            </div>
            @if (newsletterMessage()) {
              <p class="md:col-span-2 text-sm" [class.text-green-600]="!newsletterError()" [class.text-red-500]="newsletterError()">
                {{ newsletterMessage() }}
              </p>
            }
          </section>
        }
      }
    }
  `
})
export class HomePage implements OnInit, OnDestroy {
  protected readonly store = inject(EcommerceStore);
  private readonly api = inject(ApiService);
  private readonly pixel = inject(PixelService);
  private readonly settings = inject(SettingsStore);

  private readonly platformId = inject(PLATFORM_ID);
  private readonly router = inject(Router);

  /**
   * Keeps admin-authored band links as real hrefs while still navigating like a
   * SPA.
   *
   * The link is free text an admin typed, so it can be an internal path or an
   * external URL. Leaving it as a plain href reloads the whole app on every
   * category click; using routerLink alone breaks external links and loses
   * middle-click / "open in new tab" / crawlable markup. So the href stays, and
   * a plain left-click on an internal path is intercepted and routed instead.
   */
  protected onBandLink(event: MouseEvent, link: string | null | undefined): void {
    if (!link || /^(https?:)?\/\//i.test(link) || link.startsWith('mailto:')) return;
    // Let the browser own modified clicks - they mean "open elsewhere".
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button !== 0) return;
    event.preventDefault();
    void this.router.navigateByUrl(link);
  }


  protected readonly activeBanner = signal(0);
  protected readonly loading = signal(true);
  protected readonly parallax = signal(0);
  protected readonly scrolled = signal(false);
  private sliderTimer: ReturnType<typeof setInterval> | null = null;
  private scrollTicking = false;
  protected toStoreProduct = this.store.toStoreProduct.bind(this.store);

  /**
   * True once the first hero photo is on screen (or a moment has passed), which
   * is when the other slides may start downloading.
   */
  protected readonly laterSlidesReady = signal(false);

  /** Width over height of each hero photo that has loaded, by banner. */
  private readonly heroRatios = signal<Record<string, number>>({});

  /**
   * The shape of the photo on show. On a phone the photo area takes this
   * shape, so the banner is exactly as tall as its picture - no band above or
   * below it - and follows the picture when the slide changes.
   */
  protected readonly heroRatio = computed(() => {
    const ratios = this.heroRatios();
    const active = this.activeBannerObj();
    return (active && ratios[active.id]) || Object.values(ratios)[0] || 16 / 9;
  });

  protected onHeroLoad(event: Event, index: number, bannerId: string): void {
    if (index === 0) this.laterSlidesReady.set(true);
    const img = event.target as HTMLImageElement;
    if (!img.naturalWidth || !img.naturalHeight) return;
    this.heroRatios.update((r) => ({ ...r, [bannerId]: img.naturalWidth / img.naturalHeight }));
  }

  /** Current banner object — drives the hero text that re-animates on change. */
  protected readonly activeBannerObj = computed(() => {
    const banners = this.displayBanners();
    return banners[this.activeBanner()] ?? banners[0] ?? null;
  });
  /** The banner on show as a list of one, or of none while the page is loading. */
  protected readonly activeBannerList = computed(() => {
    const b = this.activeBannerObj();
    return b ? [b] : [];
  });

  protected splitWords(text: string): string[] {
    return (text ?? '').split(/\s+/).filter(Boolean);
  }

  /** rAF-throttled parallax + scroll-cue toggle. */
  private readonly onScroll = (): void => {
    if (this.scrollTicking) return;
    this.scrollTicking = true;
    requestAnimationFrame(() => {
      const y = window.scrollY || 0;
      this.parallax.set(Math.min(y * 0.3, 160));
      this.scrolled.set(y > 40);
      this.scrollTicking = false;
    });
  };

  // ── Phase 6: newsletter signup ─────────────────────────────────────────────
  protected newsletterEmail = '';
  protected readonly newsletterSubmitting = signal(false);
  protected readonly newsletterDone       = signal(false);
  protected readonly newsletterError      = signal(false);
  protected readonly newsletterMessage    = signal<string>('');

  protected subscribeNewsletter(): void {
    const email = this.newsletterEmail.trim();
    if (!email) return;
    this.newsletterSubmitting.set(true);
    this.newsletterError.set(false);
    this.newsletterMessage.set('');
    this.api.subscribeNewsletter(email, 'STOREFRONT_HOME')
      .pipe(catchError((err) => {
        this.newsletterError.set(true);
        this.newsletterMessage.set(err?.error?.message ?? 'Could not subscribe. Please try again.');
        this.newsletterSubmitting.set(false);
        return of(null);
      }))
      .subscribe((response) => {
        this.newsletterSubmitting.set(false);
        if (response) {
          this.newsletterDone.set(true);
          this.newsletterMessage.set(response.message);
          this.pixel.lead('newsletter');
        }
      });
  }

  // API data signals
  private readonly homeData = signal<{
    banners: ApiBanner[];
    featuredItems: ApiProduct[];
    newArrivalItems: ApiProduct[];
    homeSections?: ApiHomeSection[];
  } | null>(null);
  protected readonly categories = signal<ApiCategory[]>([]);

  /** Fallback trust-strip phrases (used until admin-managed settings load). */
  private readonly fallbackMarquee = [
    'Free shipping over ৳2000',
    'bKash accepted',
    '3-day easy exchange',
    'Premium materials',
    'Secure checkout',
    'Made for everyday',
  ];

  /**
   * The strip's phrases, as the shop wrote them in Settings. Whether the strip
   * is shown at all is the Home page layout's MARQUEE switch; the `enabled`
   * flag stored with the phrases is from before that and is not read.
   */
  protected readonly marquee = computed<ApiMarquee>(() => {
    const m = this.settings.settings()?.marquee;
    if (m && m.items && m.items.length > 0) return m;
    return { enabled: m?.enabled ?? true, items: this.fallbackMarquee };
  });

  /**
   * The social accounts to show with the story. A backend from before there
   * could be several sends only the one handle, which is shown on its own.
   */
  protected socialsOf(story: ApiBrandStory): ApiSocialLink[] {
    if (story.socials) return story.socials.filter((s) => !!s?.handle);
    return story.socialHandle ? [{ handle: story.socialHandle, url: story.socialUrl }] : [];
  }

  /** Which network a link belongs to, to draw its mark; 'link' for anywhere else. */
  protected networkOf(url: string | null | undefined): 'instagram' | 'facebook' | 'tiktok' | 'youtube' | 'x' | 'link' {
    let host = '';
    try {
      host = new URL(url ?? '').hostname.toLowerCase().replace(/^www\./, '');
    } catch {
      return 'link';
    }
    if (host.endsWith('instagram.com')) return 'instagram';
    if (host.endsWith('facebook.com') || host === 'fb.com' || host === 'fb.me') return 'facebook';
    if (host.endsWith('tiktok.com')) return 'tiktok';
    if (host.endsWith('youtube.com') || host === 'youtu.be') return 'youtube';
    if (host === 'x.com' || host.endsWith('twitter.com')) return 'x';
    return 'link';
  }

  /** Editorial lookbook imagery used only if the admin hasn't set gallery images. */
  protected readonly lookbook = [
    'https://images.unsplash.com/photo-1521572163474-6864f9cf17ab?auto=format&fit=crop&w=500&q=80',
    'https://images.unsplash.com/photo-1539109136881-3be0616acf4b?auto=format&fit=crop&w=500&q=80',
    'https://images.unsplash.com/photo-1503342217505-b0a15ec3261c?auto=format&fit=crop&w=500&q=80',
    'https://images.unsplash.com/photo-1485231183945-fffde7cc051e?auto=format&fit=crop&w=500&q=80',
    'https://images.unsplash.com/photo-1487412720507-e7ab37603c6f?auto=format&fit=crop&w=500&q=80',
    'https://images.unsplash.com/photo-1496747611176-843222e1e57c?auto=format&fit=crop&w=500&q=80',
  ];

  /**
   * The sections to draw below the top banner, top to bottom: the ones the
   * shop's admin left switched on, in the order they chose (Admin → Home page
   * layout). Empty until the settings are in, so nothing the shop turned off is
   * drawn first; if the settings can't be had, the page is shown as it was built.
   */
  protected readonly sections = computed<HomeSectionKey[]>(() => {
    if (!this.settings.loaded()) return [];
    const layout = this.settings.settings()?.homeLayout;
    if (!layout?.length) return [...HOME_SECTIONS];
    const known = new Set<string>(HOME_SECTIONS);
    return layout.filter((s) => s.enabled && known.has(s.key)).map((s) => s.key as HomeSectionKey);
  });

  /** Admin-managed "Our story" content (falls back until settings load). */
  private readonly fallbackStory: ApiBrandStory = {
    eyebrow: 'Our story',
    heading: 'Considered clothing, made to last.',
    body: 'Erezer is built on timeless silhouettes, premium fabrics and honest pricing — '
      + 'pieces designed to live in your wardrobe for years, not seasons.',
    ctaLabel: 'Explore the collection',
    ctaLink: '/shop',
    socials: [{ handle: '@erezer', url: 'https://instagram.com/erezer' }],
    socialHandle: '@erezer',
    socialUrl: 'https://instagram.com/erezer',
    images: [],
  };

  protected readonly brandStory = computed<ApiBrandStory>(() =>
    this.settings.settings()?.brandStory ?? this.fallbackStory);

  /** Admin-managed highlights band; empty falls back to the static count-up set. */
  protected readonly adminHighlights = computed<ApiHighlight[]>(() =>
    this.settings.settings()?.highlights ?? []);

  protected readonly galleryImages = computed<string[]>(() => {
    const imgs = this.brandStory().images;
    return imgs && imgs.length > 0 ? imgs : this.lookbook;
  });

  /**
   * The wall is filled once the admin's photos arrive (they load after the page),
   * and again whenever they change: a fresh shuffle, then tiles swap on a timer.
   */
  private readonly galleryWatcher = effect(() => {
    const images = this.galleryImages();
    this.stopGallerySwap();
    if (images.length === 0) return;
    this.fillGallery();
    this.startGallerySwap();
  });

  /** Tiles on the photo wall: one big block and five small ones. */
  private readonly GALLERY_TILES = 6;
  /** How often one tile changes picture. */
  private readonly GALLERY_SWAP_MS = 3000;
  /** The pictures on the wall right now, one per tile. */
  protected readonly gallerySlots = signal<string[]>([]);
  /** Tiles fading out while their pictures change. */
  protected readonly swappingSlots = signal<number[]>([]);

  protected isSwapping(index: number): boolean {
    return this.swappingSlots().includes(index);
  }
  /** Pictures waiting their turn, shuffled. */
  private galleryQueue: string[] = [];
  private gallerySlot = 0;
  private gallerySwap?: ReturnType<typeof setInterval>;
  private galleryFade?: ReturnType<typeof setTimeout>;

  /** A copy in random order, so the wall looks different on each visit. */
  private shuffled(images: string[]): string[] {
    const out = [...images];
    for (let i = out.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [out[i], out[j]] = [out[j], out[i]];
    }
    return out;
  }

  /** Fills the wall from a fresh shuffle; repeats pictures when there are few. */
  private fillGallery(): void {
    const images = this.galleryImages();
    if (images.length === 0) return;
    this.galleryQueue = this.shuffled(images);
    const slots: string[] = [];
    for (let i = 0; i < this.GALLERY_TILES; i++) {
      if (this.galleryQueue.length === 0) this.galleryQueue = this.shuffled(images);
      slots.push(this.galleryQueue.shift()!);
    }
    this.gallerySlots.set(slots);
    this.gallerySlot = 0;
  }

  /**
   * Every few seconds the wall rearranges itself: a tile fades out and comes
   * back with a photo that isn't on the wall, or — when every photo is already
   * up there — two tiles trade places. Left still when the tab is hidden, when
   * the visitor asked for less motion, or when there is only one photo.
   */
  private startGallerySwap(): void {
    if (typeof window === 'undefined') return;
    if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
    if (this.galleryImages().length < 2) return;
    this.gallerySwap = setInterval(() => {
      if (document.visibilityState === 'hidden') return;
      const slots = this.gallerySlots();
      if (slots.length === 0) return;
      const slot = this.gallerySlot % slots.length;
      this.gallerySlot++;

      const spare = this.galleryImages().filter((img) => !slots.includes(img));
      if (spare.length > 0) {
        if (this.galleryQueue.length === 0) this.galleryQueue = this.shuffled(spare);
        const next = this.galleryQueue.shift()!;
        this.fadeSlots([slot], (current) => current.map((img, i) => (i === slot ? next : img)));
        return;
      }

      // Every photo is already on the wall, so two tiles swap places instead.
      const others = slots.map((_, i) => i).filter((i) => i !== slot && slots[i] !== slots[slot]);
      if (others.length === 0) return;
      const other = others[Math.floor(Math.random() * others.length)];
      this.fadeSlots([slot, other], (current) => {
        const next = [...current];
        [next[slot], next[other]] = [next[other], next[slot]];
        return next;
      });
    }, this.GALLERY_SWAP_MS);
  }

  /** Fades the given tiles out, rearranges the pictures, then fades them back. */
  private fadeSlots(slots: number[], change: (current: string[]) => string[]): void {
    this.swappingSlots.set(slots);
    this.galleryFade = setTimeout(() => {
      this.gallerySlots.update(change);
      this.swappingSlots.set([]);
    }, 450);
  }

  private stopGallerySwap(): void {
    if (this.gallerySwap) clearInterval(this.gallerySwap);
    if (this.galleryFade) clearTimeout(this.galleryFade);
    this.gallerySwap = undefined;
    this.galleryFade = undefined;
    this.swappingSlots.set([]);
  }

  protected isInternal(url: string | null): boolean {
    return !!url && url.startsWith('/');
  }

  protected readonly marqueeLoop = [0, 1];

  /** Up to 6 category tiles; the band hides itself when the shop has no category yet. */
  protected readonly collectionTiles = computed(() => {
    // Six on the landing page; the rest are reachable via "Browse all".
    return this.categories().filter((c) => c.isActive).slice(0, 6).map((c) => ({
      id: c.id as number | null,
      name: c.name,
      slug: c.slug ?? null,
      // The picture uploaded for the category in the admin panel, or none.
      image: c.imageUrl?.trim() ? c.imageUrl : null,
    }));
  });

  /**
   * Banners grouped by the landing-page band they fill.
   *
   * /app/home returns every live banner in one payload, so the bands are split
   * here rather than issuing a request per band. A banner with no slot is
   * treated as HERO - that is where banners lived before the editorial bands
   * existed, so legacy rows keep behaving exactly as they did.
   */
  private readonly bannersBySlot = computed(() => {
    const grouped = new Map<ApiBannerSlot, ApiBanner[]>();
    for (const b of this.homeData()?.banners ?? []) {
      const slot = b.slot ?? 'HERO';
      const list = grouped.get(slot) ?? [];
      list.push(b);
      grouped.set(slot, list);
    }
    return grouped;
  });

  /** Banners for one band, or an empty array — every band self-hides when empty. */
  private bannersFor(slot: ApiBannerSlot): ApiBanner[] {
    return this.bannersBySlot().get(slot) ?? [];
  }

  /** First banner of a single-image band, or null. */
  private bannerFor(slot: ApiBannerSlot): ApiBanner | null {
    return this.bannersFor(slot)[0] ?? null;
  }

  // Hero: the HERO banners from the admin panel, and only those.
  //
  // There used to be three built-in stock photos shown whenever the shop's own
  // banners were not there. "Not there" included the moment before they had
  // loaded, so every visit opened on a stock photo and three dots, then
  // switched to the shop's real banners - the shop with two banners showed
  // three. Now the hero stays dark until the banners arrive, and a shop with
  // no hero banner at all gets its name in words, with no picture.
  protected readonly displayBanners = computed(() => {
    const hero = this.bannersFor('HERO');
    if (hero.length > 0) {
      return hero.map((b) => ({
        id: String(b.id),
        label: b.promotionTitle,
        title: b.promotionTitle,
        description: b.promotionDetails,
        image: b.imageUrl as string | null,
        mobileImage: b.mobileImageUrl || null,
        ctaLabel: b.ctaLabel,
        ctaLink: b.ctaLink,
      }));
    }
    if (this.loading()) return [];
    return [{
      id: 'none',
      label: 'Erezer',
      title: 'Clothing & custom t-shirts.',
      description: 'Shop the collection, or design your own.',
      image: null as string | null,
      mobileImage: null as string | null,
      ctaLabel: null as string | null,
      ctaLink: null as string | null,
    }];
  });

  // ── Editorial bands ────────────────────────────────────────────────────────
  // Each is null/empty until an admin uploads a banner for that slot, and the
  // matching section renders nothing rather than an empty frame.
  protected readonly splitLeft   = computed(() => this.bannerFor('SPLIT_LEFT'));
  protected readonly splitRight  = computed(() => this.bannerFor('SPLIT_RIGHT'));
  protected readonly customPromo = computed(() => this.bannerFor('CUSTOM_PROMO'));

  /** The 2x2 tiles, in reading order, skipping any slot with no banner. */
  protected readonly gridTiles = computed(() =>
    (['GRID_1', 'GRID_2', 'GRID_3', 'GRID_4'] as ApiBannerSlot[])
      .map((slot) => this.bannerFor(slot))
      .filter((b): b is ApiBanner => b !== null));

  /** True when at least one half of the split band has an image. */
  protected readonly hasSplitBand = computed(() => !!this.splitLeft() || !!this.splitRight());

  // Five each - one full row at the widest breakpoint. "View all products"
  // links through to the full catalogue.
  protected readonly featuredApiProducts = computed(() => (this.homeData()?.featuredItems ?? []).slice(0, 5));
  /**
   * Admin-promoted category bands, e.g. "Erezer Pink". Each renders below
   * Featured products with its own products and a link to its own page.
   * Empty ones are already filtered out server-side.
   */
  protected readonly homeSections = computed(() => this.homeData()?.homeSections ?? []);

  /** Static fallback shown only when the API returns no featured items. */
  protected readonly fallbackFeatured = computed(() => this.store.featuredProducts().slice(0, 5));
  protected readonly newArrivalProducts  = computed(() => (this.homeData()?.newArrivalItems ?? []).slice(0, 5));

  protected readonly highlights = [
    { icon: 'star',   prefix: '',   target: 4.9, decimals: 1, suffix: ' / 5',     label: 'Customer rating', description: 'Loved by shoppers across Bangladesh.' },
    { icon: 'truck',  prefix: '2–', target: 4,   decimals: 0, suffix: ' days',    label: 'Fast delivery',   description: 'Reliable nationwide shipping.' },
    { icon: 'refresh',prefix: '',   target: 3,   decimals: 0, suffix: '-day',     label: 'Easy exchanges',  description: 'Tell us within 3 days to return or exchange.' },
    { icon: 'shield', prefix: '',   target: 256, decimals: 0, suffix: '-bit SSL', label: 'Secure checkout', description: 'Protected payments, end to end.' },
  ] as const;

  ngOnInit(): void {
    this.loadHomeData();
    this.startSlider();
    if (isPlatformBrowser(this.platformId)) {
      window.addEventListener('scroll', this.onScroll, { passive: true });
    }
    // Whatever happens to the first photo, the other slides join in shortly,
    // so the slideshow never lands on a slide that isn't there.
    if (isPlatformBrowser(this.platformId)) {
      setTimeout(() => this.laterSlidesReady.set(true), 2500);
    } else {
      this.laterSlidesReady.set(true);
    }
    // A freshly opened or refreshed tab starts at the hero. Only Back/Forward
    // keep their place (the router restores those itself).
    if (isPlatformBrowser(this.platformId)) {
      const nav = performance.getEntriesByType('navigation')[0] as PerformanceNavigationTiming | undefined;
      if (nav?.type !== 'back_forward' && window.scrollY > 0) window.scrollTo(0, 0);
    }
  }

  ngOnDestroy(): void {
    if (this.sliderTimer) clearInterval(this.sliderTimer);
    if (isPlatformBrowser(this.platformId)) {
      window.removeEventListener('scroll', this.onScroll);
    }
    this.stopGallerySwap();
  }

  /** Moves to the next banner every six seconds. */
  private startSlider(): void {
    if (this.sliderTimer) clearInterval(this.sliderTimer);
    this.sliderTimer = setInterval(() => {
      this.activeBanner.update((v) => (v + 1) % Math.max(1, this.displayBanners().length));
    }, 6000);
  }

  /** A dot was pressed: show that banner, and give it its full six seconds. */
  protected showBanner(index: number): void {
    this.activeBanner.set(index);
    this.startSlider();
  }

  private loadHomeData(): void {
    this.loading.set(true);
    this.api.getHomeData().pipe(
      catchError(() => of(null))
    ).subscribe((data) => {
      if (data) {
        this.homeData.set({
          banners: data.banners,
          featuredItems: data.featuredItems,
          newArrivalItems: data.newArrivalItems ?? [],
          homeSections: data.homeSections ?? [],
        });
        this.categories.set(data.categories ?? []);
        // also seed the store with all products from home data
        const all = [
          ...data.popularItems,
          ...data.featuredItems,
          ...(data.newArrivalItems ?? []),
          // Promoted-category products too, so their cards resolve like any other.
          ...(data.homeSections ?? []).flatMap((s) => s.products),
        ];
        this.store.seedApiProducts(all);
      }
      this.loading.set(false);
    });
  }
}
