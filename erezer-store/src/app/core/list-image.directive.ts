import { Directive, ElementRef, HostListener, Input, Renderer2 } from '@angular/core';

/**
 * Where the light copy of a shop picture lives: the same bucket, in its `sm/`
 * folder, under the same name (`…/product-images/abc.png` → `…/product-images/sm/abc.png`).
 * The server makes it on upload (640 px wide, about a tenth of the size), and
 * once for pictures uploaded before. Anything else is returned as it is.
 */
export function lightCopyUrl(url: string | null | undefined): string {
  if (!url) return '';
  const m = /^(https?:\/\/[^?#]+\/(?:product-images|banner-images))\/([^/?#]+)$/.exec(url);
  return m ? `${m[1]}/sm/${m[2]}` : url;
}

/**
 * A picture shown small (cards, lists, cart, search, thumbnails): asks for its
 * light copy, and shows the original if the copy isn't there. Also loads it
 * only as it scrolls near.
 *
 * The product page's big photo and the banners keep a plain `[src]`: there the
 * shop shows the original exactly as uploaded (the owner's choice).
 *
 *   <img [listImg]="product.image" alt="" class="…" />
 */
@Directive({ selector: 'img[listImg]', standalone: true })
export class ListImageDirective {
  private original = '';
  private fellBack = false;

  constructor(private readonly el: ElementRef<HTMLImageElement>, private readonly renderer: Renderer2) {
    const img = el.nativeElement;
    if (!img.hasAttribute('loading')) renderer.setAttribute(img, 'loading', 'lazy');
    if (!img.hasAttribute('decoding')) renderer.setAttribute(img, 'decoding', 'async');
  }

  @Input() set listImg(url: string | null | undefined) {
    this.original = url ?? '';
    this.fellBack = false;
    const src = lightCopyUrl(this.original);
    if (src) this.renderer.setAttribute(this.el.nativeElement, 'src', src);
    else this.renderer.removeAttribute(this.el.nativeElement, 'src');
  }

  /** No light copy yet (or it failed): the original, once. */
  @HostListener('error')
  protected onError(): void {
    if (this.fellBack || !this.original || this.el.nativeElement.getAttribute('src') === this.original) return;
    this.fellBack = true;
    this.renderer.setAttribute(this.el.nativeElement, 'src', this.original);
  }
}
