package kn.org.deliverybackend.repository;

import kn.org.deliverybackend.entity.InvoiceAppSync;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface InvoiceAppSyncRepository extends JpaRepository<InvoiceAppSync, Short> {
}
