package com.digithink.zsretail.core.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO for reading and updating company information.
 * Maps to the single-row CompanyInformation entity (id=1).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CompanyInformationDTO {

    private String companyName;
    private String logoBase64;
    private String matriculeFiscal;
    private String address;
    private String city;
    private String postalCode;
    private String country;
    private String phone;
    private String fax;
    private String email;
    private String website;
    private String bankName;
    private String bankAccount;
    private String rib;
    private String invoiceFooterNote; // the A4 invoices' footer (3.5.0 step 6: no longer on the tickets)

    /**
     * 3.13.0, a save only: the names of the fields the user changed (CompanyField), the only ones written; null: all of them, as
     * before. A page opened before the head office sent a value never puts the old one back.
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private List<String> fields;
}
