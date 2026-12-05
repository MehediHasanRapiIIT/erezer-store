package kn.org.deliverybackend.integration.invoiceapp;

import kn.org.deliverybackend.entity.InvoiceAppSync;
import kn.org.deliverybackend.entity.Order;
import kn.org.deliverybackend.entity.OrderInvoiceSend;
import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.CancelReply;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.StatusChange;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.StatusPage;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppSettingsService.Connection;
import kn.org.deliverybackend.repository.InvoiceAppSyncRepository;
import kn.org.deliverybackend.repository.OrderInvoiceSendRepository;
import kn.org.deliverybackend.repository.OrderRepository;
import kn.org.deliverybackend.service.OrderHistoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Statuses coming back from Erezer Invoice, and customer cancellations going there. */
class InvoiceStatusSyncTest {

    private final InvoiceAppSettingsService settings = mock(InvoiceAppSettingsService.class);
    private final InvoiceAppClient client = mock(InvoiceAppClient.class);
    private final InvoiceAppSyncRepository syncRepository = mock(InvoiceAppSyncRepository.class);
    private final OrderInvoiceSendRepository sentRepository = mock(OrderInvoiceSendRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final OrderHistoryService history = mock(OrderHistoryService.class);
    private final InvoiceEditSync editSync = mock(InvoiceEditSync.class);
    private final InvoiceStatusSync sync = new InvoiceStatusSync(settings, client, syncRepository, sentRepository, orders, history, editSync);

    private final Connection to = new Connection("http://invoice.test", "ezs_key");
    private final InvoiceAppSync state = new InvoiceAppSync();
    private final Order order = new Order();
    private final OrderInvoiceSend sent = new OrderInvoiceSend();

    @BeforeEach
    void aSentOrder() {
        state.setId(InvoiceAppSync.ID);
        state.setLastChange(40);
        state.setStarted(true);
        when(syncRepository.findById(InvoiceAppSync.ID)).thenReturn(Optional.of(state));
        when(settings.connection()).thenReturn(Optional.of(to));
        when(sentRepository.findByCancelPendingTrue()).thenReturn(List.of());

        order.setId(UUID.randomUUID());
        order.setOrderNumber("EZ-100001");
        order.setOrderStatus("PLACED");
        sent.setOrderId(order.getId());
        when(orders.findByOrderNumberAndDeletedFalse("EZ-100001")).thenReturn(Optional.of(order));
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));
        when(sentRepository.findById(order.getId())).thenReturn(Optional.of(sent));
        when(history.applyFromInvoiceApp(any(), any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(true);
    }

    @Test
    void aShippedParcelBringsItsSteadfastTrackingAndNoStaffNote() {
        page(change(41, "PROCESSING", "SHIPPED", "Rapi", "Steadfast", "SF12345", "Booked, fragile"));

        InvoiceStatusSync.Result result = sync.check();

        assertEquals(1, result.applied());
        assertNull(result.error());
        verify(history).applyFromInvoiceApp(eq(order.getId()), eq(OrderStatus.SHIPPED), isNull(), eq("Erezer Invoice: Rapi"),
                eq("Steadfast"), eq("SF12345"), eq("https://steadfast.com.bd/t/SF12345"), eq(false));
        assertEquals("SHIPPED", sent.getInvoiceStatus());
        assertEquals(41, state.getLastChange(), "carries on from here next time");
        assertNull(state.getLastError());
    }

    @Test
    void holdIsShownButTheShopOrderStays() {
        page(change(41, "ACCEPTED", "ON_HOLD", "Rapi", null, null, null));
        assertEquals(0, sync.check().applied());
        verify(history, never()).applyFromInvoiceApp(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        assertEquals("ON_HOLD", sent.getInvoiceStatus(), "the order page shows Erezer Invoice says Hold");
    }

    @Test
    void anOrderNeverSentFromHereIsLeftAlone() {
        when(sentRepository.findById(order.getId())).thenReturn(Optional.empty());
        page(change(41, "PLACED", "ACCEPTED", "Rapi", null, null, null));
        assertEquals(0, sync.check().applied());
        verify(history, never()).applyFromInvoiceApp(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        assertEquals(41, state.getLastChange());
    }

    @Test
    void anUnnamedChangeSaysStaff() {
        page(change(41, "OUT_FOR_DELIVERY", "DELIVERED", null, "Steadfast", "SF1", null));
        sync.check();
        verify(history).applyFromInvoiceApp(eq(order.getId()), eq(OrderStatus.DELIVERED), isNull(), eq("Erezer Invoice: staff"),
                isNull(), isNull(), isNull(), eq(false));
    }

    @Test
    void whenErezerInvoiceIsDownNothingMovesAndTheReasonIsKept() {
        when(client.statusChanges(eq(to), anyLong(), anyInt()))
                .thenThrow(new InvoiceAppClient.UnreachableException("Erezer Invoice couldn't be reached."));
        InvoiceStatusSync.Result result = sync.check();
        assertEquals("Erezer Invoice couldn't be reached.", result.error());
        assertEquals("Erezer Invoice couldn't be reached.", state.getLastError());
        assertEquals(40, state.getLastChange(), "nothing skipped: the next check starts at the same place");
        assertTrue(state.getCheckedAt() != null);
    }

    @Test
    void switchedOffNothingIsAsked() {
        state.setEnabled(false);
        sync.check();
        verify(client, never()).statusChanges(any(), anyLong(), anyInt());
        assertFalse(sync.followsInvoice(order.getId()));
    }

    @Test
    void aSentOrderFollowsErezerInvoice() {
        when(sentRepository.existsById(order.getId())).thenReturn(true);
        assertTrue(sync.followsInvoice(order.getId()));
        when(settings.connection()).thenReturn(Optional.empty());
        assertFalse(sync.followsInvoice(order.getId()), "not connected: staff change it here");
    }

    @Test
    void aCustomerCancelIsPassedOn() {
        when(client.cancel(to, "EZ-100001", "Changed my mind")).thenReturn(new CancelReply("CANCELLED", "CANCELLED"));
        sync.customerCancelled(order.getId(), "Changed my mind");
        assertFalse(sent.isCancelPending());
        assertEquals("CANCELLED", sent.getInvoiceStatus());
        assertNull(sent.getCancelProblem());
    }

    @Test
    void aCustomerCancelAfterTheParcelLeftIsFlagged() {
        when(client.cancel(to, "EZ-100001", null)).thenReturn(new CancelReply("TOO_LATE", "SHIPPED"));
        sync.customerCancelled(order.getId(), null);
        assertEquals("The customer cancelled on the website, but in Erezer Invoice it is already shipped. Stop the parcel there if you can.",
                sent.getCancelProblem());
    }

    @Test
    void aCustomerCancelWaitsWhileErezerInvoiceIsDownThenGoes() {
        when(client.cancel(to, "EZ-100001", null)).thenThrow(new InvoiceAppClient.UnreachableException("down"));
        sync.customerCancelled(order.getId(), null);
        assertTrue(sent.isCancelPending(), "kept for the next check");

        when(sentRepository.findByCancelPendingTrue()).thenReturn(List.of(sent));
        org.mockito.Mockito.doReturn(new CancelReply("CANCELLED", "CANCELLED")).when(client).cancel(to, "EZ-100001", null);
        page();
        sync.check();
        assertFalse(sent.isCancelPending());
    }

    @Test
    void aCancelThatCameFromErezerInvoiceIsNotSentBack() {
        sent.setInvoiceStatus("CANCELLED");
        sync.customerCancelled(order.getId(), null);
        verify(client, never()).cancel(any(), any(), any());
    }

    @Test
    void theFirstCheckOnlyNotesWhereOrdersStandAndSendsNoEmail() {
        state.setStarted(false);
        state.setLastChange(0);
        page(change(5, null, "PLACED", "Erezer website", null, null, null),
                change(9, "PLACED", "ACCEPTED", "Rapi", null, null, null),
                new StatusChange(12, "EZ-100001", "ACCEPTED", "DELIVERED", null, "Steadfast", Instant.parse("2026-11-20T08:00:00Z"),
                        "Steadfast", "SF1", "DELIVERED"));

        InvoiceStatusSync.Result result = sync.check();

        assertTrue(result.firstLook());
        assertEquals(1, result.seen(), "one sent order noted");
        assertEquals(0, result.applied());
        verify(history, never()).applyFromInvoiceApp(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        assertEquals("DELIVERED", sent.getInvoiceStatus(), "the order page shows Erezer Invoice says Delivered");
        assertEquals(12, state.getLastChange(), "old changes are behind it");
        assertTrue(state.isStarted());

        // From now on, new changes apply as usual.
        page(change(13, "DELIVERED", "RETURNED", "Rapi", null, null, null));
        assertEquals(1, sync.check().applied());
        verify(history).applyFromInvoiceApp(eq(order.getId()), eq(OrderStatus.RETURNED), isNull(), eq("Erezer Invoice: Rapi"),
                isNull(), isNull(), isNull(), eq(false));
    }

    @Test
    void theFirstLookReadsPastOnePage() {
        state.setStarted(false);
        state.setLastChange(0);
        when(client.statusChanges(eq(to), eq(0L), anyInt()))
                .thenReturn(new StatusPage(List.of(change(3, "PLACED", "ACCEPTED", "Rapi", null, null, null)), true));
        when(client.statusChanges(eq(to), eq(3L), anyInt()))
                .thenReturn(new StatusPage(List.of(change(8, "ACCEPTED", "PROCESSING", "Rapi", null, null, null)), false));
        sync.check();
        assertEquals(8, state.getLastChange());
        assertEquals("PROCESSING", sent.getInvoiceStatus());
    }

    @Test
    void staffMatchAnOrderThatWasAheadInErezerInvoiceQuietly() {
        sent.setInvoiceStatus("DELIVERED");
        assertTrue(sync.canMatch("PLACED", "DELIVERED"));
        assertFalse(sync.canMatch("DELIVERED", "PROCESSING"), "never back");
        assertFalse(sync.canMatch("ACCEPTED", "ON_HOLD"), "no such step here");

        assertEquals(OrderStatus.DELIVERED, sync.match(order.getId(), "Rapi"));
        verify(history).applyFromInvoiceApp(eq(order.getId()), eq(OrderStatus.DELIVERED), isNull(),
                eq("Matched Erezer Invoice: Rapi"), isNull(), isNull(), isNull(), eq(true));
    }

    @Test
    void nothingToMatchIsRefused() {
        sent.setInvoiceStatus("ON_HOLD");
        org.junit.jupiter.api.Assertions.assertThrows(kn.org.deliverybackend.exception.InvalidRequestException.class,
                () -> sync.match(order.getId(), "Rapi"));
    }

    @Test
    void onlySteadfastGetsALink() {
        assertEquals("https://steadfast.com.bd/t/AB12", InvoiceStatusSync.trackingUrl("Steadfast Courier", "AB12"));
        assertNull(InvoiceStatusSync.trackingUrl("Pathao", "AB12"));
        assertNull(InvoiceStatusSync.trackingUrl("Steadfast", "a/../../x"), "only a plain code");
    }

    // ── helpers ──

    private void page(StatusChange... changes) {
        when(client.statusChanges(eq(to), anyLong(), anyInt())).thenReturn(new StatusPage(List.of(changes), false));
    }

    private static StatusChange change(long id, String from, String to, String who, String courier, String tracking, String note) {
        return new StatusChange(id, "EZ-100001", from, to, note, who, Instant.parse("2026-12-01T08:00:00Z"), courier, tracking, to);
    }
}
