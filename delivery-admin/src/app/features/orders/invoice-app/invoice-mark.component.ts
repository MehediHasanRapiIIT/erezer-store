import { Component, computed, input } from '@angular/core';
import { InvoiceSentMark, invoiceStatusLabel } from '../../../core/services/invoice-app.service';

/**
 * "In Invoice ✓" beside an order that reached Erezer Invoice; hover says when, by whom and its status there. When the
 * shop's status differs from Erezer Invoice's (e.g. On hold there), or a customer's cancel came too late, it says so.
 */
@Component({
  selector: 'app-invoice-mark',
  standalone: true,
  template: `
    @if (mark(); as m) {
      <span class="inline-flex flex-wrap items-center gap-1">
        <span class="inline-flex items-center gap-1 rounded-full border border-indigo-200 bg-indigo-50 px-2 py-0.5 text-[11px] font-semibold text-indigo-700 whitespace-nowrap"
          [title]="title()" data-testid="invoice-mark">
          In Invoice ✓
        </span>
        @if (m.cancelProblem) {
          <span class="rounded-full border border-red-200 bg-red-50 px-2 py-0.5 text-[11px] font-semibold text-red-700 whitespace-nowrap"
            [title]="m.cancelProblem" data-testid="invoice-mark-cancel-problem">⚠️ Cancelled too late</span>
        } @else if (differs()) {
          <span class="rounded-full border border-amber-200 bg-amber-50 px-2 py-0.5 text-[11px] font-semibold text-amber-700 whitespace-nowrap"
            title="Its status in Erezer Invoice" data-testid="invoice-mark-status">Invoice: {{ label() }}</span>
        }
      </span>
    }
  `,
})
export class InvoiceMarkComponent {
  readonly mark = input<InvoiceSentMark | undefined | null>(null);
  /** The shop's status of the order, to spot a difference; leave out to show none. */
  readonly shopStatus = input<string | null | undefined>(null);

  protected readonly label = computed(() => invoiceStatusLabel(this.mark()?.invoiceStatus));
  protected readonly differs = computed(() => {
    const there = this.mark()?.invoiceStatus;
    const here = this.shopStatus();
    return !!there && !!here && there !== here.toUpperCase();
  });

  protected readonly title = computed(() => {
    const m = this.mark();
    if (!m) return '';
    const when = new Date(m.sentAt).toLocaleString('en-GB', {
      day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit', hour12: true, timeZone: 'Asia/Dhaka',
    });
    const parts = [`Sent to Erezer Invoice ${when}${m.sentBy ? ' by ' + m.sentBy : ''}`];
    if (m.invoiceOrderId) parts.push(`Erezer Invoice order #${m.invoiceOrderId}`);
    if (m.invoiceStatus) parts.push(`${invoiceStatusLabel(m.invoiceStatus)} there`);
    if (m.missingPhotos > 0) parts.push(`${m.missingPhotos} photo${m.missingPhotos === 1 ? '' : 's'} missing`);
    return parts.join(' · ');
  });
}
