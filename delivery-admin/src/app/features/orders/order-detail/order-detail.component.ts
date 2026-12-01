import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { Router, ActivatedRoute } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { catchError, of } from 'rxjs';
import { SidebarComponent } from '../../../shared/sidebar/sidebar.component';
import { OrderService } from '../../../core/services/order.service';
import {
  OrderItem,
  OrderResponse,
  OrderStatus,
  OrderStatusOption,
  OrderTrackingResponse,
} from '../../../core/models/api.models';
import { parseApiError } from '../../../core/utils/api-error.util';
import { PermissionService } from '../../../core/services/permission.service';
import { NoticeService } from '../../../core/services/notice.service';
import { ConfirmService } from '../../../core/services/confirm.service';
import { OrderNotesComponent } from '../order-notes/order-notes.component';
import { BkashRefundComponent } from '../bkash-refund/bkash-refund.component';
import { CustomerHistoryComponent } from '../customer-history/customer-history.component';
import { InvoiceAppService, InvoiceSendResult, InvoiceSentMark, invoiceStatusLabel } from '../../../core/services/invoice-app.service';
import { InvoiceSendDialogComponent } from '../invoice-app/invoice-send-dialog.component';
import { InvoiceMarkComponent } from '../invoice-app/invoice-mark.component';

// Display order for the lifecycle timeline (PENDING omitted — it's a legacy alias;
// "In production" is no longer a step). "Call confirmed" is optional.
const TIMELINE: OrderStatus[] = [
  'PLACED',
  'ACCEPTED',
  'CALL_CONFIRMED',
  'PROCESSING',
  'SHIPPED',
  'OUT_FOR_DELIVERY',
  'DELIVERED',
];

@Component({
  selector: 'app-order-detail',
  standalone: true,
  imports: [FormsModule, SidebarComponent, OrderNotesComponent, BkashRefundComponent, CustomerHistoryComponent,
    InvoiceSendDialogComponent, InvoiceMarkComponent],
  templateUrl: './order-detail.component.html',
})
export class OrderDetailComponent implements OnInit {
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private orderService = inject(OrderService);
  private readonly notices = inject(NoticeService);
  private sanitizer = inject(DomSanitizer);
  protected readonly perms = inject(PermissionService);
  private readonly invoiceApp = inject(InvoiceAppService);
  private readonly confirm = inject(ConfirmService);

  // ── Erezer Invoice ─────────────────────────────────────────────────────────
  /** "In Invoice ✓" once this order reached Erezer Invoice. */
  readonly invoiceMark = signal<InvoiceSentMark | null>(null);
  /** Its status is changed in Erezer Invoice: the status form gives way to a note. */
  readonly followsInvoice = computed(() => !!this.invoiceMark()?.statusFollowsInvoice);
  /** What Erezer Invoice says when it differs from here (e.g. "On hold"), else null. */
  readonly invoiceSays = computed(() => {
    const status = this.invoiceMark()?.invoiceStatus;
    return status && status !== this.currentStatus() ? invoiceStatusLabel(status) : null;
  });
  /** Why what Erezer Invoice says isn't applied here. */
  readonly invoiceSaysWhy = computed(() => {
    const there = this.invoiceMark()?.invoiceStatus;
    const here = this.currentStatus();
    if (there === 'ON_HOLD' || there === 'PLACED') return 'The shop has no such step, so it stays here as it is.';
    if (this.invoiceMark()?.canMatch) return 'It changed there before statuses started coming back here.';
    if (here === 'CANCELLED') return 'It is already cancelled here, so it stays cancelled.';
    if (here === 'RETURNED') return 'It is already returned here, so it stays returned.';
    return 'It isn’t applied here because it would move the order back.';
  });
  readonly checkingInvoice = signal(false);
  readonly invoiceSending = signal(0);
  readonly invoiceResults = signal<InvoiceSendResult[] | null>(null);

  readonly order = signal<OrderResponse | null>(null);
  /** A product picture opened full size from the items list. */
  readonly previewImage = signal<{ url: string; name: string } | null>(null);
  readonly tracking = signal<OrderTrackingResponse | null>(null);
  readonly statusOptions = signal<OrderStatusOption[]>([]);

  readonly selectedStatus = signal<OrderStatus>('PLACED');
  readonly statusNote = signal('');
  readonly courierName = signal('');

  // Invoice modal state
  readonly invoiceModalOpen = signal(false);
  readonly invoiceLoading = signal(false);          // fetching the preview PDF
  readonly invoiceBusy = signal(false);             // send in progress
  readonly invoiceMessage = signal('');
  readonly invoiceError = signal('');
  readonly invoicePreviewUrl = signal<SafeResourceUrl | null>(null);
  private invoiceBlob: Blob | null = null;
  private invoiceObjectUrl: string | null = null;

  readonly trackingNumber = signal('');
  /** The courier's tracking page, linked from the customer's "shipped" email. */
  readonly trackingUrl = signal('');

  readonly isUpdating = signal(false);
  readonly updateError = signal('');
  readonly updateSuccess = signal(false);

  /** Current status drawn from the tracking endpoint when available, else order. */
  readonly currentStatus = computed<OrderStatus>(() => {
    const t = this.tracking();
    if (t) return t.currentStatus;
    const raw = this.order()?.orderStatus ?? 'PLACED';
    return (raw === 'PENDING' ? 'PLACED' : raw) as OrderStatus;
  });

  /** Statuses the admin is allowed to transition to right now. */
  readonly allowedNext = computed<OrderStatus[]>(() => {
    const current = this.currentStatus();
    const opt = this.statusOptions().find((s) => s.status === current);
    return opt ? opt.allowedNext : [];
  });

  /** The allowed next statuses this person may actually pick (Cancel has its own permission). */
  readonly permittedNext = computed<OrderStatus[]>(() => this.allowedNext().filter((s) => this.mayMoveTo(s)));

  /** Show the note/courier fields and Update button only to people who can change the status. */
  readonly statusFormVisible = computed(() =>
    this.allowedNext().length === 0
      ? this.perms.canAny('orders.status', 'orders.cancel')
      : this.permittedNext().length > 0);

  readonly statusChanged = computed(() => this.selectedStatus() !== this.currentStatus());

  readonly shippingFieldsRequired = computed(() => this.selectedStatus() === 'SHIPPED');

  // ── lifecycle ──────────────────────────────────────────────────────────────

  ngOnInit(): void {
    // Router-state order (from the list) gives an instant render; the id comes
    // from the route so the page also works on refresh / deep-link.
    const stateOrder = history.state?.order as OrderResponse | undefined;
    const orderId = stateOrder?.id ?? this.route.snapshot.paramMap.get('orderId') ?? undefined;

    if (!orderId) {
      this.router.navigate(['/orders']);
      return;
    }

    if (stateOrder) this.applyOrder(stateOrder);

    // Always fetch fresh so edits (address/phone) and status changes show the
    // latest — the list data passed via state can be stale.
    this.orderService.getAdminOrder(orderId).subscribe({
      next: (o) => this.applyOrder(o),
      error: () => { if (!stateOrder) this.router.navigate(['/orders']); },
    });

    this.loadTracking(orderId);
    this.loadStatusOptions();
    this.loadInvoiceMark(orderId);
  }

  private loadInvoiceMark(orderId: string): void {
    this.invoiceApp.sent([orderId]).subscribe({
      next: (marks) => this.invoiceMark.set(marks[orderId] ?? null),
      error: () => {},
    });
  }

  /** Sends this order, with its photos, to Erezer Invoice; the dialog says how it went. */
  sendToInvoice(): void {
    const order = this.order();
    if (!order || this.invoiceSending() > 0) return;
    this.invoiceResults.set(null);
    this.invoiceSending.set(1);
    this.invoiceApp.send([order.id]).subscribe({
      next: (results) => {
        this.invoiceResults.set(results);
        this.loadInvoiceMark(order.id);
      },
      error: (err) => {
        this.invoiceSending.set(0);
        this.notices.error('Not sent', parseApiError(err));
      },
    });
  }

  /** Asks Erezer Invoice for new statuses now, then shows this order again. */
  checkInvoiceNow(): void {
    const order = this.order();
    if (!order || this.checkingInvoice()) return;
    this.checkingInvoice.set(true);
    this.invoiceApp.checkNow().subscribe({
      next: (r) => {
        this.checkingInvoice.set(false);
        this.notices.success('Checked Erezer Invoice', r.message);
        this.orderService.getAdminOrder(order.id).subscribe({ next: (o) => this.applyOrder(o) });
        this.loadTracking(order.id);
        this.loadInvoiceMark(order.id);
      },
      error: (err) => {
        this.checkingInvoice.set(false);
        this.notices.error('Couldn’t check', parseApiError(err));
      },
    });
  }

  /** Brings this order up to Erezer Invoice's status, quietly (the customer was told at the time, or has the parcel). */
  async matchInvoice(): Promise<void> {
    const order = this.order();
    const says = this.invoiceSays();
    if (!order || !says) return;
    const ok = await this.confirm.ask({
      title: `Update this order to ${says}?`,
      message: 'It matches Erezer Invoice. The customer gets no email or SMS about it.',
      confirmLabel: `Update to ${says}`,
    });
    if (!ok) return;
    this.invoiceApp.match(order.id).subscribe({
      next: (r) => {
        this.notices.success('Updated', r.message);
        this.orderService.getAdminOrder(order.id).subscribe({ next: (o) => this.applyOrder(o) });
        this.loadTracking(order.id);
        this.loadInvoiceMark(order.id);
      },
      error: (err) => this.notices.error('Not updated', parseApiError(err)),
    });
  }

  closeInvoiceSend(): void {
    this.invoiceSending.set(0);
    this.invoiceResults.set(null);
  }

  /** After a bKash refund: the Paid badge shows what went back. */
  reloadOrder(): void {
    const o = this.order();
    if (o) this.orderService.getAdminOrder(o.id).subscribe({ next: (fresh) => this.order.set(fresh) });
  }

  private applyOrder(o: OrderResponse): void {
    this.order.set(o);
    this.selectedStatus.set(this.defaultSelection());
    this.courierName.set(o.courierName ?? '');
    this.trackingNumber.set(o.trackingNumber ?? '');
  }

  private loadTracking(orderId: string): void {
    this.orderService.getTracking(orderId)
      .pipe(catchError(() => of(null)))
      .subscribe((t) => {
        this.tracking.set(t);
        if (t) {
          // Default the dropdown to the first legal next state if any.
          this.selectedStatus.set(this.defaultSelection());
        }
      });
  }

  private loadStatusOptions(): void {
    this.orderService.getStatusOptions()
      .pipe(catchError(() => of([] as OrderStatusOption[])))
      .subscribe((opts) => {
        this.statusOptions.set(opts);
        // Re-default selectedStatus once options arrive.
        if (this.selectedStatus() === this.currentStatus()) this.selectedStatus.set(this.defaultSelection());
      });
  }

  // ── nav helpers ────────────────────────────────────────────────────────────

  goBack(): void {
    this.router.navigate(['/orders']);
  }

  /** Opens the screen where the customer's details, the items and the prices can be corrected. */
  editOrder(): void {
    const o = this.order();
    if (o) this.router.navigate(['/orders', o.id, 'edit']);
  }

  /** Open the preview modal and fetch the PDF (auth-fetched blob → embedded preview). */
  printInvoice(): void {
    const order = this.order();
    if (!order) return;

    this.invoiceModalOpen.set(true);
    this.invoiceLoading.set(true);
    this.invoiceMessage.set('');
    this.invoiceError.set('');
    this.revokeInvoiceUrl();
    this.invoiceBlob = null;
    this.invoicePreviewUrl.set(null);

    // Without "Download invoices" the preview can't be fetched; the modal then only offers Send.
    if (!this.perms.can('orders.invoice.print')) {
      this.invoiceLoading.set(false);
      return;
    }

    this.orderService.getInvoicePdf(order.id).subscribe({
      next: (blob) => {
        this.invoiceBlob = blob;
        this.invoiceObjectUrl = URL.createObjectURL(blob);
        // #view=FitH tells the built-in PDF viewer to fit the page width.
        this.invoicePreviewUrl.set(
          this.sanitizer.bypassSecurityTrustResourceUrl(this.invoiceObjectUrl + '#view=FitH'),
        );
        this.invoiceLoading.set(false);
      },
      error: () => {
        this.invoiceLoading.set(false);
        this.invoiceError.set('Could not load the invoice preview.');
      },
    });
  }

  /** Email the invoice (PDF attached) + SMS the customer. */
  sendInvoice(): void {
    const order = this.order();
    if (!order || this.invoiceBusy()) return;
    this.invoiceBusy.set(true);
    this.invoiceMessage.set('Sending…');
    this.invoiceError.set('');

    this.orderService.sendInvoice(order.id).subscribe({
      next: (res) => {
        this.invoiceBusy.set(false);
        this.invoiceMessage.set(res.message);
        this.notices.success('Invoice sent', res.message);
      },
      error: (err) => {
        this.invoiceBusy.set(false);
        this.invoiceError.set(parseApiError(err) || 'Could not send the invoice.');
      },
    });
  }

  /** Save the previewed PDF to disk. */
  downloadInvoice(): void {
    if (!this.invoiceObjectUrl) return;
    const order = this.order();
    // Same as the number printed on the invoice: EZ-583882 → INV-583882.
    const ref = !order ? 'invoice'
      : order.orderNumber ? 'INV-' + order.orderNumber.trim().replace(/^EZ-/i, '').toUpperCase()
      : 'INV-' + order.id.slice(0, 8).toUpperCase();
    const a = document.createElement('a');
    a.href = this.invoiceObjectUrl;
    a.download = `${ref}.pdf`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
  }

  /** Close the modal and release the object URL. */
  closeInvoiceModal(): void {
    this.invoiceModalOpen.set(false);
    this.invoicePreviewUrl.set(null);
    this.invoiceBlob = null;
    this.invoiceMessage.set('');
    this.invoiceError.set('');
    this.revokeInvoiceUrl();
  }

  private revokeInvoiceUrl(): void {
    if (this.invoiceObjectUrl) {
      URL.revokeObjectURL(this.invoiceObjectUrl);
      this.invoiceObjectUrl = null;
    }
  }

  scrollToStatus(): void {
    document.getElementById('status-update-panel')
      ?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }

  // ── timeline ──────────────────────────────────────────────────────────────

  timeline(): { label: string; status: OrderStatus; done: boolean; time?: string }[] {
    // "Call confirmed" is optional: done only if the order went through it, and
    // marked as skipped once the order moved past without it.
    const called = this.currentStatus() === 'CALL_CONFIRMED'
      || !!this.tracking()?.history.some((h) => h.toStatus === 'CALL_CONFIRMED');
    const o = this.order();
    if (!o) return [];
    const current = this.currentStatus();
    if (current === 'CANCELLED' || current === 'RETURNED') {
      return [];
    }
    const currIdx = TIMELINE.indexOf(current);
    return TIMELINE.map((s, i) => {
      const reached = currIdx >= 0 && i <= currIdx;
      const skipped = s === 'CALL_CONFIRMED' && reached && !called;
      return {
        label: this.statusLabel(s) + (skipped ? ' (skipped)' : ''),
        status: s,
        done: reached && !skipped,
        time: i === 0 ? this.formatDate(o.createdAt) : undefined,
      };
    });
  }

  // ── status update ──────────────────────────────────────────────────────────

  /** Cancelling needs "Cancel orders"; every other move needs "Change order status". */
  /**
   * What the "Next status" list starts on: the next step of an order on its way.
   * A delivered order stays as it is: its only next step is Returned, which is
   * never offered as the ready-made choice.
   */
  private defaultSelection(): OrderStatus {
    const current = this.currentStatus();
    if (current === 'DELIVERED') return current;
    // The next step forward, never Cancelled as the ready-made choice.
    return this.permittedNext().find((s) => s !== 'CANCELLED') ?? this.permittedNext()[0] ?? current;
  }

  /** Whether moving to this status emails the customer: only these four steps do. */
  protected emailsCustomer(status: OrderStatus): boolean {
    return status === 'ACCEPTED' || status === 'SHIPPED' || status === 'DELIVERED' || status === 'CANCELLED';
  }

  private mayMoveTo(status: OrderStatus): boolean {
    return this.perms.can(status === 'CANCELLED' ? 'orders.cancel' : 'orders.status');
  }

  /** After a full bKash refund: cancel the order, telling the customer where the money went. */
  cancelAfterRefund(): void {
    this.selectedStatus.set('CANCELLED');
    this.statusNote.set('Your payment has been refunded to your bKash account.');
    this.onUpdateStatus();
  }

  onUpdateStatus(): void {
    const o = this.order();
    if (!o) return;

    if (this.shippingFieldsRequired() && (!this.courierName().trim() || !this.trackingNumber().trim())) {
      this.updateError.set('Courier and tracking number are required when marking as Shipped.');
      return;
    }

    this.isUpdating.set(true);
    this.updateError.set('');
    this.updateSuccess.set(false);

    this.orderService.updateOrderStatusFull(o.id, {
      status: this.selectedStatus(),
      note: this.statusNote().trim() || undefined,
      courierName: this.courierName().trim() || undefined,
      trackingNumber: this.trackingNumber().trim() || undefined,
      trackingUrl: this.trackingUrl().trim() || undefined,
    }).subscribe({
      next: (updated) => {
        this.order.set(updated);
        this.statusNote.set('');
        this.isUpdating.set(false);
        this.updateSuccess.set(true);
        this.notices.success('Order status updated', this.statusLabel(this.selectedStatus()));
        this.loadTracking(updated.id);
        setTimeout(() => this.updateSuccess.set(false), 3000);
      },
      error: (err) => {
        this.updateError.set(parseApiError(err));
        this.isUpdating.set(false);
      },
    });
  }

  // ── formatting helpers ─────────────────────────────────────────────────────

  statusLabel(status: string): string {
    switch (status) {
      case 'PLACED':           return 'Placed';
      case 'PENDING':          return 'Placed';
      case 'ACCEPTED':         return 'Accepted';
      case 'CALL_CONFIRMED':   return 'Call confirmed';
      case 'IN_PRODUCTION':    return 'In production';
      case 'PROCESSING':       return 'Processing';
      case 'SHIPPED':          return 'Shipped';
      case 'OUT_FOR_DELIVERY': return 'Out for delivery';
      case 'DELIVERED':        return 'Delivered';
      case 'CANCELLED':        return 'Cancelled';
      case 'RETURNED':         return 'Returned';
      default:                 return status;
    }
  }

  statusBadgeClass(status: string): string {
    switch (status?.toUpperCase()) {
      case 'PLACED':
      case 'PENDING':           return 'bg-yellow-100 text-yellow-700';
      case 'ACCEPTED':          return 'bg-blue-100 text-blue-700';
      case 'CALL_CONFIRMED':    return 'bg-teal-100 text-teal-700';
      case 'IN_PRODUCTION':     return 'bg-sky-100 text-sky-700';
      case 'PROCESSING':        return 'bg-orange-100 text-orange-700';
      case 'SHIPPED':           return 'bg-purple-100 text-purple-700';
      case 'OUT_FOR_DELIVERY':  return 'bg-indigo-100 text-indigo-700';
      case 'DELIVERED':         return 'bg-emerald-100 text-emerald-700';
      case 'CANCELLED':         return 'bg-red-100 text-red-600';
      case 'RETURNED':          return 'bg-amber-100 text-amber-700';
      default:                  return 'bg-gray-100 text-gray-600';
    }
  }

  private normalizeStatus(raw: string): OrderStatus {
    const upper = (raw || '').toUpperCase();
    return upper === 'PENDING' ? 'PLACED' : (upper as OrderStatus);
  }

  formatDate(dateStr: string): string {
    if (!dateStr) return '—';
    // "07 Oct 2026, 9:43 PM": Bangladesh time, 12-hour.
    const d = new Date(dateStr);
    return d.toLocaleDateString('en-GB', { day: '2-digit', month: 'short', year: 'numeric' })
      + ', ' + d.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit', hour12: true });
  }

  formatAmount(amount: number | string): string {
    return Number(amount).toLocaleString('en-BD', { minimumFractionDigits: 2 });
  }

  shortId(id: string): string {
    return id ? '#' + id.slice(0, 8).toUpperCase() : '—';
  }

  /** "Size M" label from an order line's snapshotted variant (size-only). */
  variantLabel(item: OrderItem): string {
    const chosen = item.variantSize || item.variantName || '';
    // "Size M" for a plain size; a colour or fit with it ("White / Regular Fit / M") speaks for itself.
    return /^(\d?X{0,3}[SML]|\d{1,3})$/i.test(chosen.trim()) ? `Size ${chosen}` : chosen;
  }

  /** Render the custom-measurements JSON ("{"Chest":38,"Length":40,"comments":"…"}") as readable text. */
  customMeasurementText(item: OrderItem): string {
    if (!item.customMeasurements) return '';
    try {
      const data = JSON.parse(item.customMeasurements) as Record<string, unknown>;
      const parts: string[] = [];
      for (const [key, value] of Object.entries(data)) {
        if (value == null || value === '') continue;
        const label = key === 'comments' ? 'Notes' : key;
        parts.push(`${label}: ${value}`);
      }
      return parts.join(' · ');
    } catch {
      return item.customMeasurements;
    }
  }

  subtotal(): number {
    const o = this.order();
    if (!o) return 0;
    return o.orderItems.reduce((sum, item) => sum + item.priceAtOrder * item.quantity, 0);
  }

  grandTotal(): number {
    const o = this.order();
    if (!o) return 0;
    return this.subtotal() + Number(o.deliveryCharge ?? 0);
  }
}
