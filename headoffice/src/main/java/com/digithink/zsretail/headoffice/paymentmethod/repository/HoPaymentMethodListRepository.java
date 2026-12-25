package com.digithink.zsretail.headoffice.paymentmethod.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodList;

public interface HoPaymentMethodListRepository extends JpaRepository<HoPaymentMethodList, Long> {
}
