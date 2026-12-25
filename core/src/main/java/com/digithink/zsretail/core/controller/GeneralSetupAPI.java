package com.digithink.zsretail.core.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.LocationService;
import com.digithink.zsretail.core.service.GeneralSetupRowCheck;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("general-setup")
@Log4j2
public class GeneralSetupAPI extends _BaseController<GeneralSetup, Long, GeneralSetupService> {

	/** 3.12.0: every write (PUT, POST, DELETE) needs the right of the General setup page; the reads need none (the till reads). */
	static final String STORE_PERMISSION = "read:admin-general-setup";

	/** The same page of a head office, whose Roles page lists only its own keys. */
	static final String HEAD_OFFICE_PERMISSION = "read:admin-headoffice-general-setup";

	@Autowired
	private LocationService locationService;

	@Autowired
	private CustomerService customerService;

	@Autowired
	private CurrentUserProvider users;

	@Autowired
	private ApplicationModeService applicationModeService;

	/**
	 * 3.12.0: on a store whose payment methods are the head office's, and on a head office; null elsewhere, nothing more is
	 * checked.
	 */
	@Autowired(required = false)
	private GeneralSetupRowCheck paymentMethodSettings;

	/** 3.12.0: the four settings of the payment methods' cards refused (GeneralSetupRowCheck); else as before. */
	@Override
	@PostMapping
	public ResponseEntity<?> create(@RequestBody GeneralSetup setting) {
		ResponseEntity<?> forbidden = refusedWithoutRight();
		if (forbidden != null) {
			return forbidden;
		}
		if (paymentMethodSettings != null) {
			try {
				paymentMethodSettings.checkRow(setting.getId(), setting.getCode());
			} catch (IllegalStateException e) {
				return refused(e);
			}
		}
		return super.create(setting);
	}

	/** 3.12.0: as {@link #create}. */
	@Override
	@DeleteMapping("/{id}")
	public ResponseEntity<?> deleteById(@PathVariable Long id) {
		ResponseEntity<?> forbidden = refusedWithoutRight();
		if (forbidden != null) {
			return forbidden;
		}
		if (paymentMethodSettings != null) {
			try {
				paymentMethodSettings.checkRow(id, null);
			} catch (IllegalStateException e) {
				return refused(e);
			}
		}
		return super.deleteById(id);
	}

	/**
	 * Find GeneralSetup by code
	 * GET /general-setup/findByCode?code=CODE
	 */
	@GetMapping("/findByCode")
	public ResponseEntity<?> findByCode(@RequestParam String code) {
		try {
			log.info("GeneralSetupAPI::findByCode: {}", code);
			GeneralSetup setup = service.findByCode(code);
			if (setup == null) {
				return ResponseEntity.status(HttpStatus.NOT_FOUND)
						.body(createErrorResponse("GeneralSetup not found with code: " + code));
			}
			return ResponseEntity.ok(setup);
		} catch (Exception e) {
			log.error("GeneralSetupAPI::findByCode:error: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(createErrorResponse(getDetailedMessage(e)));
		}
	}

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody GeneralSetup updatedSetting) {
        ResponseEntity<?> forbidden = refusedWithoutRight();
        if (forbidden != null) {
            return forbidden;
        }
        try {
            String oldValue = service.findById(id).map(GeneralSetup::getValeur).orElse(null);
            GeneralSetup saved = service.updateFromAdmin(id, updatedSetting, null);

            // If this is DEFAULT_LOCATION, update the Location entity
            if ("DEFAULT_LOCATION".equals(saved.getCode()) && oldValue != null && !oldValue.equals(updatedSetting.getValeur())) {
                updateLocationDefaultFlag(updatedSetting.getValeur());
            }

            // If this is PASSENGER_CUSTOMER, update the Customer entity
            if ("PASSENGER_CUSTOMER".equals(saved.getCode()) && oldValue != null && !oldValue.equals(updatedSetting.getValeur())) {
                updateCustomerDefaultFlag(updatedSetting.getValeur());
            }

            return ResponseEntity.ok(saved);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(createErrorResponse(e.getMessage()));
        } catch (IllegalStateException e) {
            return refused(e);
        } catch (Exception e) {
            String detailedMessage = getDetailedMessage(e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(createErrorResponse(detailedMessage));
        }
    }

    /** 403 of a logged user whose role lacks the page's right, whatever the write; null when the role holds it. */
    private ResponseEntity<?> refusedWithoutRight() {
        String key = applicationModeService.isHeadOffice() ? HEAD_OFFICE_PERMISSION : STORE_PERMISSION;
        if (users.currentUserHasPermission(key)) {
            return null;
        }
        log.warn("GeneralSetupAPI: refused without the right {}", key);
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(createErrorResponse("Changing a setting needs the right " + key + "."));
    }

    private ResponseEntity<?> refused(IllegalStateException e) {
        if (e instanceof CodedRefusal) {
            // 3.2.0: a refusal with a code (e.g. the store's drawer choice): {error, code, params}, shown by the
            // front in the language of the screen
            CodedRefusal refusal = (CodedRefusal) e;
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("error", e.getMessage());
            body.put("code", refusal.getCode());
            body.put("params", refusal.getParams());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(createErrorResponse(e.getMessage()));
    }

    private void updateLocationDefaultFlag(String locationCode) {
        try {
            // Unset all current default locations
            locationService.findAll().forEach(location -> {
                if (Boolean.TRUE.equals(location.getIsDefault())) {
                    location.setIsDefault(false);
                    try {
                        locationService.save(location);
                    } catch (Exception e) {
                        log.error("Error updating location default flag: " + e.getMessage(), e);
                    }
                }
            });

            // Set the new default location
            locationService.findAll().stream()
                    .filter(location -> locationCode.equals(location.getLocationCode()))
                    .findFirst()
                    .ifPresent(location -> {
                        location.setIsDefault(true);
                        try {
                            locationService.save(location);
                        } catch (Exception e) {
                            log.error("Error setting location as default: " + e.getMessage(), e);
                        }
                    });
        } catch (Exception e) {
            log.error("Error updating location default flags: " + e.getMessage(), e);
        }
    }

    private void updateCustomerDefaultFlag(String customerCode) {
        try {
            // Unset all current default customers
            customerService.findAll().forEach(customer -> {
                if (Boolean.TRUE.equals(customer.getIsDefault())) {
                    customer.setIsDefault(false);
                    try {
                        customerService.save(customer);
                    } catch (Exception e) {
                        log.error("Error updating customer default flag: " + e.getMessage(), e);
                    }
                }
            });

            // Set the new default customer
            customerService.findAll().stream()
                    .filter(customer -> customerCode.equals(customer.getCustomerCode()))
                    .findFirst()
                    .ifPresent(customer -> {
                        customer.setIsDefault(true);
                        try {
                            customerService.save(customer);
                        } catch (Exception e) {
                            log.error("Error setting customer as default: " + e.getMessage(), e);
                        }
                    });
        } catch (Exception e) {
            log.error("Error updating customer default flags: " + e.getMessage(), e);
        }
    }
}

