package kn.org.deliverybackend.repository;

import kn.org.deliverybackend.entity.OrderInvoiceSend;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface OrderInvoiceSendRepository extends JpaRepository<OrderInvoiceSend, UUID> {

    /** Customer cancellations Erezer Invoice hasn't heard about yet. */
    java.util.List<OrderInvoiceSend> findByCancelPendingTrue();

    /** Changes made here that Erezer Invoice hasn't got yet. */
    java.util.List<OrderInvoiceSend> findByEditPendingTrue();
}
