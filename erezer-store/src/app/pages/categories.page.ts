import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { catchError, of } from 'rxjs';
import { ApiService } from '../core/api.service';
import { ApiCategory } from '../core/api.models';
import { RevealDirective } from '../core/reveal.directive';
import { SeoService } from '../core/seo.service';

import { ListImageDirective } from '../core/list-image.directive';
/** Categories revealed per click of "View more". */
const PAGE_SIZE = 9;

/**
 * Every collection, in one place — reached from the home page's "Browse all".
 *
 * Shows nine at a time and grows in nine-category steps rather than paginating.
 * A shop has few enough categories that they all arrive in one request, so the
 * button only reveals what is already loaded; there is no extra round trip and
 * no page reload to lose the reader's place.
 */
@Component({
  selector: 'app-categories-page',
  standalone: true,
  imports: [ListImageDirective, RouterLink, RevealDirective],
  template: `
    <section class="relative full-bleed mb-8 border-b border-neutral-200 px-4 pb-8 sm:px-6 lg:px-8 dark:border-neutral-800" appReveal>
      <p class="flex items-center gap-3 text-xs font-semibold uppercase tracking-[0.32em] text-neutral-500 dark:text-neutral-400">
        <span class="h-px w-10 bg-neutral-400 dark:bg-neutral-600"></span>
        Collections
      </p>
      <!-- Size set directly: app-section-title hardcodes 1.875rem and ties with
           Tailwind's text-* utilities on specificity. -->
      <h1 class="mt-4 text-4xl font-semibold leading-[1.05] tracking-[-0.02em] md:text-5xl xl:text-6xl">Shop by category</h1>
      <!-- The count is left out on a phone; "Loading…" still shows there. -->
      <p class="app-muted mt-4 text-base" [class.max-sm:hidden]="!loading()" data-testid="result-count">
        {{ loading() ? 'Loading…' : (total() + ' ' + (total() === 1 ? 'collection' : 'collections')) }}
      </p>
    </section>

    @if (!loading() && total() === 0) {
      <div class="py-20 text-center">
        <p class="app-muted text-sm">No collections yet.</p>
        <a routerLink="/shop" class="btn-primary mt-6 inline-flex">Browse the shop</a>
      </div>
    } @else {
      <!-- Same treatment as the home page's collection band: edge to edge, no
           gaps, square corners. -->
      <section class="relative full-bleed grid grid-cols-2 lg:grid-cols-3">
        @for (cat of visible(); track cat.id; let i = $index) {
          <a [routerLink]="cat.slug ? ['/', cat.slug] : ['/shop']"
            [queryParams]="cat.slug ? {} : { category: cat.id }"
            class="group relative block aspect-[4/5] overflow-hidden lg:aspect-auto lg:h-[34rem] xl:h-[38rem]"
            [appReveal]="i % 9">
            <!-- A category with no picture of its own gets a plain tile. -->
            @if (cat.imageUrl?.trim(); as image) {
              <img [listImg]="image" [alt]="cat.name" data-testid="category-tile-image"
                class="h-full w-full object-cover transition-transform duration-[900ms] ease-out group-hover:scale-105" />
            } @else {
              <span class="block h-full w-full bg-gradient-to-br from-neutral-600 to-neutral-900 ring-1 ring-inset ring-white/10" data-testid="category-tile-plain"></span>
            }
            <span class="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/75 via-black/15 to-transparent"></span>
            <span class="absolute inset-x-0 bottom-0 p-3 sm:p-6">
              <span class="block text-[9px] font-medium uppercase tracking-[0.18em] text-white/70 sm:text-[11px] sm:tracking-[0.22em]">Collection</span>
              <span class="mt-0.5 block text-base font-semibold leading-tight tracking-tight text-white sm:mt-1 sm:text-2xl">{{ cat.name }}</span>
              <span class="mt-1.5 inline-flex items-center gap-1.5 text-xs font-medium text-white sm:mt-3 sm:text-sm">
                Shop now
                <svg xmlns="http://www.w3.org/2000/svg" class="h-4 w-4 transition-transform duration-300 group-hover:translate-x-1"
                  fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M13.5 4.5L21 12m0 0l-7.5 7.5M21 12H3" />
                </svg>
              </span>
            </span>
          </a>
        }
      </section>

      @if (hasMore()) {
        <div class="py-12 text-center">
          <button type="button" (click)="showMore()" class="btn-primary px-8 py-3">
            View more ({{ remaining() }})
          </button>
        </div>
      }
    }
  `,
})
export class CategoriesPage {
  private readonly api = inject(ApiService);
  private readonly seo = inject(SeoService);

  private readonly categories = signal<ApiCategory[]>([]);
  protected readonly loading = signal(true);
  private readonly shown = signal(PAGE_SIZE);

  protected readonly total = computed(() => this.categories().length);
  protected readonly visible = computed(() => this.categories().slice(0, this.shown()));
  protected readonly remaining = computed(() => Math.max(0, this.total() - this.shown()));
  protected readonly hasMore = computed(() => this.remaining() > 0);

  constructor() {
    this.seo.update({
      title: 'All Collections',
      description: 'Browse every Erezer collection: t-shirts, hoodies and more.',
    });

    this.api.getCategories().pipe(catchError(() => of([] as ApiCategory[]))).subscribe((cats) => {
      // Main categories only; each one's page lists its subcategories.
      this.categories.set(cats.filter((c) => c.isActive !== false && c.parentId == null));
      this.loading.set(false);
    });
  }

  protected showMore(): void {
    this.shown.update((n) => n + PAGE_SIZE);
  }
}
