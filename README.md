# ZS Retail Backend Application

## Overview
Complete Point of Sale (POS) backend application with role-based access control and full POS functionality.

## Features
- **Simple Role System**: Three roles (Admin, Responsible, POS User)
- **JWT Authentication**: Secure token-based authentication
- **User Management**: Create, update, and manage users
- **Generic CRUD System**: Powerful generic API for quick entity creation
- **Complete POS System**: 9 entities with 72 REST endpoints
- **RESTful API**: Well-documented endpoints
- **Spring Boot**: Modern Java backend framework

## POS Entities Implemented
✅ **Customer** - Customer management  
✅ **Item** - Product catalog (products, services, packages)  
✅ **PaymentMethod** - Payment methods (cash, cards, mobile, etc.)  
✅ **SalesHeader & SalesLine** - Sales transactions with session tracking  
✅ **PaymentHeader** - Multiple payment methods per ticket (cash + cheque, etc.)  
✅ **CashierSession** - Cashier shift management (open/close sessions)  
✅ **CashCountDetail** - Detailed cash counting at session closure

## Technology Stack
- Java 11
- Spring Boot 2.3.9
- Spring Security with JWT
- JPA/Hibernate
- SQL Server
- Maven

## Projects and applications
Several Maven projects under the parent `pom.xml` of this folder (code cleanup step 6): `erp-api`, `core`,
the connectors (`connectors/emtop`, `connectors/happyness`, listed by `connectors/pom.xml`), and two applications, each its WAR: `store` (`StoreApplication`) and
`headoffice` (`HeadOfficeApplication`); `network-tests` holds the tests that need both. `mvn -DskipTests clean package`
builds `store/target/zsretail-store-<version>.war` and `headoffice/target/zsretail-headoffice-<version>.war`; each is
deployed alone in its Tomcat as `zsretailws.war` (`docs/deploy-note.md`). The map of the projects: `CLAUDE.md`.

## Quick Start

### Prerequisites
- Java 11
- Maven 3.6+
- SQL Server Database

### Configuration
Update database configuration in the installation's outside file (copied from `docs/config/reference-store.properties` or `reference-headoffice.properties`, `docs/deployment-modes.md`):
```properties
spring.datasource.url=jdbc:sqlserver://localhost;databaseName=pos_db
spring.datasource.username=your_username
spring.datasource.password=your_password
```

### Running the Application
```bash
mvn spring-boot:run
```

### The first sign-in

A new database has one user, `admin`, with the password `P@ssw0rd`. The first sign-in asks for a new one before anything else. The
administrator then creates the other users on the Users page (`docs/modules/sign-in.md`, "The factory passwords").

## API Documentation
Once running, access Swagger UI at:
```
http://localhost:444/zsretail/api/swagger-ui.html
```

## Role System

### ADMIN
Full system access - can manage users and all POS operations.

### RESPONSIBLE
Management access - can view and manage inventory, products, reports, but cannot manage users.

### POS_USER
Basic POS operations - cashier access to sell products and create tickets.

## API Endpoints

### Authentication
```bash
POST /zsretail/api/login
Headers: username=<login>, password=<password>
```

### User Management
`/user-account` (the Users page): see `UserAccountAPI`.

### POS Entities (All entities follow same pattern)

An entity whose controller extends `_CrudController` has 5 REST endpoints (`docs/generics.md`):
```
GET    /{entity}                  # List all
GET    /{entity}/{id}             # Get by ID
POST   /{entity}                  # Create
PUT    /{entity}/{id}             # Update
DELETE /{entity}/{id}             # Delete
```

**Examples:**
- `/zsretail/api/customer` - Customer management
- `/zsretail/api/item` - Product catalog
- `/zsretail/api/payment-method` - Payment methods
- `/zsretail/api/sales-header` - Sales transactions
- `/zsretail/api/payment-header` - Payment processing
- `/zsretail/api/cashier-session` - Cashier shift management
- `/zsretail/api/cash-count-detail` - Cash counting details

See [ENTITIES_IMPLEMENTATION.md](ENTITIES_IMPLEMENTATION.md) for complete details.

## Login Response
```json
{
  "role": "ADMIN",
  "fullName": "System Administrator",
  "token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
  "status": 200
}
```

## Documentation

- [SIMPLE_DESIGN.md](SIMPLE_DESIGN.md) - Simple role-based design details
- [GENERICS_DOCUMENTATION.md](GENERICS_DOCUMENTATION.md) - Complete guide to the generic CRUD system
- [ENHANCEMENTS_SUMMARY.md](ENHANCEMENTS_SUMMARY.md) - What was improved
- [FINAL_STATUS.md](FINAL_STATUS.md) - Project completion status
- **[ENTITIES_IMPLEMENTATION.md](ENTITIES_IMPLEMENTATION.md)** - Complete POS entities documentation
- **[SESSION_MANAGEMENT.md](SESSION_MANAGEMENT.md)** - Cashier session workflow guide
- **[DATA_INITIALIZATION.md](DATA_INITIALIZATION.md)** - Initial test data for Hammai Group Tunisia
- **[RELATIONSHIPS_DESIGN.md](RELATIONSHIPS_DESIGN.md)** - Entity relationships, fetch types, and design decisions
- **[FRONTEND_INTEGRATION.md](FRONTEND_INTEGRATION.md)** - Frontend integration guide and API configuration

## Generic CRUD System

This project includes a powerful generic system for creating CRUD APIs quickly:

**Create a complete CRUD API in 5 minutes!**

```java
// 1. Model
@Entity
public class Product extends _BaseEntity {
    private String name;
    private Double price;
}

// 2. Repository
public interface ProductRepository extends _BaseRepository<Product, Long> {}

// 3. Service
@Service
public class ProductService extends _BaseService<Product, Long> {
    @Autowired private ProductRepository repository;
    @Override protected _BaseRepository<Product, Long> getRepository() {
        return repository;
    }
}

// 4. Controller
@RestController
@RequestMapping("product")
public class ProductAPI extends _CrudController<Product, Long, ProductService> {}
```

That's it! You now have:
- ✅ 8 REST endpoints
- ✅ Advanced search
- ✅ Audit trail
- ✅ Soft delete
- ✅ Error handling

## License
Copyright (c) DigiThink
