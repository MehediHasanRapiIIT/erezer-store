package kn.org.deliverybackend.integration.invoiceapp;

import kn.org.deliverybackend.dto.OrderEditRequestDTO;
import kn.org.deliverybackend.entity.InvoiceAppSync;
import kn.org.deliverybackend.entity.Order;
import kn.org.deliverybackend.entity.OrderInvoiceSend;
import kn.org.deliverybackend.entity.OrderItem;
import kn.org.deliverybackend.exception.InvalidRequestException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.EditCustomer;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.EditItem;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.EditPage;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.OrderEdit;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.Reply;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppDtos.Outcome;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppSettingsService.Connection;
import kn.org.deliverybackend.repository.InvoiceAppSyncRepository;
import kn.org.deliverybackend.repository.OrderInvoiceSendRepository;
import kn.org.deliverybackend.repository.OrderRepository;
import kn.org.deliverybackend.service.impl.OrderEditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Order changes both ways with Erezer Invoice, until the order ships. */
class InvoiceEditSyncTest {

    private final InvoiceAppSettingsService settings = mock(InvoiceAppSettingsService.class);
    private final InvoiceAppClient client = mock(InvoiceAppClient.class);
    private final InvoiceAppSyncRepository syncRepository = mock(InvoiceAppSyncRepository.class);
    private final OrderInvoiceSendRepository sentRepository = mock(OrderInvoiceSendRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final InvoiceOrderBuilder builder = mock(InvoiceOrderBuilder.class);
    private final OrderEditService editService = mock(OrderEditService.class);
    private final InvoiceEditSync sync = new InvoiceEditSync(settings, client, syncRepository, sentRepository, orders, builder, editService);

    private final Connection to = new Connection("http://invoice.test", "ezs_key");
    private final InvoiceAppSync state = new InvoiceAppSync();
    private final Order order = new Order();
    private final OrderInvoiceSend sent = new OrderInvoiceSend();
    private final OrderItem tee = new OrderItem();
    private final OrderItem cap = new OrderItem();
    private final InvoiceOrderBuilder.Prepared prepared = new InvoiceOrderBuilder.Prepared(null, List.of(), 0);

    @BeforeEach
    void aSentOrder() {
        state.setId(InvoiceAppSync.ID);
        state.setStarted(true);
        when(syncRepository.findById(InvoiceAppSync.ID)).thenReturn(Optional.of(state));
        when(settings.connection()).thenReturn(Optional.of(to));

        order.setId(UUID.randomUUID());
        order.setOrderNumber("EZ-100001");
        order.setOrderStatus("ACCEPTED");
        sent.setOrderId(order.getId());
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));
        when(orders.findByOrderNumberAndDeletedFalse("EZ-100001")).thenReturn(Optional.of(order));
        when(sentRepository.findById(order.getId())).thenReturn(Optional.of(sent));
        when(sentRepository.existsById(order.getId())).thenReturn(true);
        when(builder.build(order)).thenReturn(prepared);

        tee.setId(UUID.randomUUID());
        cap.setId(UUID.randomUUID());
        when(builder.linesByKey(order)).thenReturn(Map.of("ts-00012|l|black", tee, "cp-00003||red", cap));
    }

    // ── here → Erezer Invoice ──

    @Test
    void aChangeHereReachesErezerInvoice() {
        when(client.update(to, "EZ-100001", prepared)).thenReturn(new Reply(Outcome.SENT, 152L, null, 0));
        sync.push(order.getId());
        verify(client).update(to, "EZ-100001", prepared);
        assertFalse(sent.isEditPending());
        assertNull(sent.getEditProblem());
    }

    @Test
    void whenErezerInvoiceIsDownTheChangeWaitsThenGoes() {
        when(client.update(to, "EZ-100001", prepared)).thenThrow(new InvoiceAppClient.UnreachableException("down"));
        sync.push(order.getId());
        assertTrue(sent.isEditPending());

        org.mockito.Mockito.doReturn(new Reply(Outcome.SENT, 152L, null, 0)).when(client).update(to, "EZ-100001", prepared);
        when(sentRepository.findByEditPendingTrue()).thenReturn(List.of(sent));
        sync.retryPending(to);
        assertFalse(sent.isEditPending());
    }

    @Test
    void whenErezerInvoiceRefusesTheOrderPageSaysWhy() {
        when(client.update(to, "EZ-100001", prepared))
                .thenReturn(new Reply(Outcome.FAILED, 152L, "In Erezer Invoice it is already shipped, so it can no longer be changed.", 0));
        sync.push(order.getId());
        assertEquals("Erezer Invoice didn't take the change: In Erezer Invoice it is already shipped, so it can no longer be changed.",
                sent.getEditProblem());
    }

    @Test
    void aShippedOrderIsntSentAndCantBeEdited() {
        order.setOrderStatus("SHIPPED");
        sync.push(order.getId());
        verify(client, never()).update(any(), anyString(), any());
        assertTrue(sync.editingClosed(order.getId()));

        order.setOrderStatus("PROCESSING");
        assertFalse(sync.editingClosed(order.getId()));
        state.setEnabled(false);
        order.setOrderStatus("SHIPPED");
        assertFalse(sync.editingClosed(order.getId()), "switched off: the shop is in charge again");
    }

    @Test
    void anOrderNeverSentIsLeftAlone() {
        when(sentRepository.findById(order.getId())).thenReturn(Optional.empty());
        sync.push(order.getId());
        verify(client, never()).update(any(), anyString(), any());
    }

    // ── Erezer Invoice → here ──

    @Test
    void anEditThereIsAppliedHereLikeEditOrder() {
        when(builder.findProduct("SH-00009", "M", "Blue")).thenReturn(Optional.of(new InvoiceOrderBuilder.Pick(9L, 90L)));
        when(builder.findProduct("MUG-1", null, null)).thenReturn(Optional.empty());
        when(editService.edit(eq(order.getId()), any(), eq(true), eq("Erezer Invoice: Rapi"))).thenReturn(List.of("changed"));

        boolean changed = sync.applyEdit(edit(
                new EditItem("Drop Shoulder Tee", "TS-00012", "Black", "L", new BigDecimal("500"), 3),    // 2 → 3
                // the cap was removed there
                new EditItem("Shirt", "SH-00009", "Blue", "M", new BigDecimal("900"), 1),                // added, a shop product
                new EditItem("Mug", "MUG-1", null, null, new BigDecimal("200"), 1),                       // added, not a shop product
                new EditItem("Custom size charge: Tee", null, null, null, new BigDecimal("150"), 1)));    // a charge, not a product

        assertTrue(changed);
        ArgumentCaptor<OrderEditRequestDTO> request = ArgumentCaptor.forClass(OrderEditRequestDTO.class);
        verify(editService).edit(eq(order.getId()), request.capture(), eq(true), eq("Erezer Invoice: Rapi"));
        OrderEditRequestDTO r = request.getValue();
        assertEquals("Flat 5B, Banani", r.getDeliveryAddress());
        assertEquals("01712345678", r.getCustomerPhone());
        assertEquals(new BigDecimal("60"), r.getShippingFee());
        assertEquals(new BigDecimal("100"), r.getDiscountAmount());
        assertEquals(2, r.getItems().size(), "the tee and the shirt; the cap left out, so removed");
        assertEquals(tee.getId(), r.getItems().get(0).getId());
        assertEquals(3, r.getItems().get(0).getQuantity());
        assertNull(r.getItems().get(1).getId());
        assertEquals(9L, r.getItems().get(1).getProductId());
        assertEquals(90L, r.getItems().get(1).getVariantId());
        assertEquals("A product added in Erezer Invoice isn't a shop product, so it isn't on the order here: Mug (MUG-1). The totals differ.",
                sent.getEditProblem());
    }

    @Test
    void anEditThereAfterTheOrderShippedHereIsntCopied() {
        order.setOrderStatus("SHIPPED");
        assertFalse(sync.applyEdit(edit(new EditItem("Drop Shoulder Tee", "TS-00012", "Black", "L", new BigDecimal("500"), 3))));
        verify(editService, never()).edit(any(), any(), anyBoolean(), any());
        assertEquals("It was changed in Erezer Invoice after it was shipped here, so the change wasn't copied.", sent.getEditProblem());
    }

    @Test
    void aChangeThatBreaksAShopRuleIsExplained() {
        when(editService.edit(any(), any(), anyBoolean(), any()))
                .thenThrow(new InvalidRequestException("That does not look like a phone number."));
        assertFalse(sync.applyEdit(edit(new EditItem("Drop Shoulder Tee", "TS-00012", "Black", "L", new BigDecimal("500"), 2))));
        assertEquals("A change made in Erezer Invoice couldn't be copied here: That does not look like a phone number.", sent.getEditProblem());
    }

    @Test
    void theFirstLookOnlyMovesPastOldEdits() {
        when(client.orderEdits(eq(to), anyLong(), anyInt())).thenReturn(new EditPage(List.of(
                edit(new EditItem("Drop Shoulder Tee", "TS-00012", "Black", "L", new BigDecimal("500"), 9))), false));
        assertEquals(0, sync.pull(to, state, false));
        verify(editService, never()).edit(any(), any(), anyBoolean(), any());
        assertEquals(5, state.getLastEdit());
    }

    private OrderEdit edit(EditItem... items) {
        return new OrderEdit(5, "EZ-100001", "Rapi", Instant.parse("2026-12-05T08:00:00Z"), "ACCEPTED",
                new EditCustomer("Rahim Uddin", "01712345678", "rahim@example.com", "Flat 5B, Banani"),
                new BigDecimal("60"), new BigDecimal("100"), List.of(items));
    }
}
