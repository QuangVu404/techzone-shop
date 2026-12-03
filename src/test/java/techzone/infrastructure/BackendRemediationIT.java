package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import techzone.application.service.*;
import techzone.domain.catalog.*;
import techzone.domain.customer.FullName;
import techzone.domain.order.*;

@SpringBootTest(classes=TechZoneApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BackendRemediationIT {
    @Test void continuationRechecksDeadlineAfterWaitingForTheOrderLockFollowingProviderLookup() throws Exception {
        SalesOrder order=pending(newCart());var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        PaymentGateway provider=new PaymentGateway() {
            public Continuation lookupContinuation(long id,String key,PaymentMethod method) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();entered.countDown();
                try {assertThat(release.await(5,TimeUnit.SECONDS)).isTrue();} catch(InterruptedException e) {throw new IllegalStateException(e);}
                return new Continuation("https://pay.example.test/live",Instant.now().plusSeconds(600));
            }
            public GatewayPaymentResult lookupPayment(long id,String key,PaymentMethod method) {throw new AssertionError();}
            public GatewayPaymentResult initiatePayment(long id,BigDecimal amount,String key,PaymentMethod method) {throw new AssertionError("No charge during lookup");}
            public GatewayPaymentResult capture(String ref,String key) {throw new AssertionError();}
            public void cancel(String ref) {throw new AssertionError();}
        };
        var reader=new CheckoutUseCase(orders,inventory,carts,catalog,provider,manager);
        try(var pool=Executors.newSingleThreadExecutor();var held=data.getConnection()) {
            var future=pool.submit(()->reader.viewPaymentContinuation(order.getCustomer().getCustomerId(),order.getOrderId()));
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            Instant deadline=Instant.now().plusMillis(500);
            jdbc.update("update stock_reservation set expires_at=? where order_item_id in (select order_item_id from order_item where order_id=?)",UtcJdbc.timestamp(deadline),order.getOrderId());
            held.setAutoCommit(false);held.createStatement().executeQuery("select order_id from sales_order where order_id="+order.getOrderId()+" for update").close();release.countDown();
            while(Instant.now().isBefore(deadline.plusMillis(100)))Thread.sleep(20);
            assertThat(future.isDone()).isFalse();held.commit();
            CheckoutResult result=future.get(5,TimeUnit.SECONDS);assertThat(result.getNextAction()).isNull();assertThat(result.getContinuationStatus()).isEqualTo("RECONCILING");
        }
    }
    @Test void schedulerAdvancesPastMalformedHistoricalOrderWithoutEditingItsSnapshot() {
        SalesOrder malformed=pending(newCart()),valid=pending(newCart());
        jdbc.update("update shipping_contact set country_code='12' where order_id=?",malformed.getOrderId());
        PaymentGateway provider=new PaymentGateway() {
            public GatewayPaymentResult lookupPayment(long id,String key,PaymentMethod method) {return BackendRemediationIT.this.capture(valid);}
            public GatewayPaymentResult initiatePayment(long id,BigDecimal amount,String key,PaymentMethod method) {throw new AssertionError("No retry charge");}
            public GatewayPaymentResult capture(String ref,String key) {throw new AssertionError();}
            public void cancel(String ref) {throw new AssertionError();}
        };
        var recovery=new CheckoutUseCase(orders,inventory,carts,catalog,provider,manager);
        new CheckoutReconciliationJob(recovery,new NotificationDispatchUseCase(notifications,orders,(k,id,n,e)->{},50,1),10).reconcilePending();
        assertThat(orders.findById(valid.getOrderId()).getOrderStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(jdbc.queryForObject("select country_code from shipping_contact where order_id=?",String.class,malformed.getOrderId())).isEqualTo("12");
        assertThat(jdbc.queryForObject("select order_status from sales_order where order_id=?",String.class,malformed.getOrderId())).isEqualTo("PENDING_PAYMENT");
    }
    @Test void aggregateReadKeepsOneSnapshotWhenRealPaymentWriterCommitsBetweenSelects() throws Exception {
        long cart=newCart();SalesOrder before=pending(cart);var once=new java.util.concurrent.atomic.AtomicBoolean(true);
        DataSource interleaving=new org.springframework.jdbc.datasource.AbstractDataSource() {
            public Connection getConnection(String u,String p) throws java.sql.SQLException {return getConnection();}
            public Connection getConnection() throws java.sql.SQLException {
                var connection=data.getConnection();
                return (Connection)java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class[]{Connection.class},(proxy,method,args)->{
                    if(method.getName().equals("prepareStatement") && args[0] instanceof String sql && sql.contains("from shipping_contact sc") && once.compareAndSet(true,false)) confirm(before);
                    try {return method.invoke(connection,args);} catch(java.lang.reflect.InvocationTargetException e) {throw e.getCause();}
                });
            }
        };
        var reader=new OrderRepository(new TechZoneDatabase(interleaving));
        SalesOrder observed=reader.findById(before.getOrderId());
        assertThat(once).isFalse();
        assertThat(observed.getOrderStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(observed.getPayments().getFirst().getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(observed.getItems()).hasSize(1);assertThat(observed.getShippingContact().getRecipientName().getDisplayName()).isEqualTo("Tester");
        assertThat(orders.findById(before.getOrderId()).getOrderStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(orders.findById(before.getOrderId()).getPayments().getFirst().getPaymentStatus()).isEqualTo(PaymentStatus.CAPTURED);
    }

    @Test void historicalBadRecipientsBecomeTerminalWithoutProfileReplacementOrRepeatedDispatch() {
        long cart=newCart();SalesOrder order=pending(cart);confirm(order);
        jdbc.update("update confirmation_notification set recipient_email=null where order_id=?",order.getOrderId());
        jdbc.update("update app_user set email='new-profile@example.test' where user_id=?",owner(cart));
        var sends=new AtomicInteger();var dispatcher=new NotificationDispatchUseCase(notifications,orders,(k,id,n,e)->sends.incrementAndGet(),50,1);
        dispatcher.dispatchDue();dispatcher.dispatchDue();
        var row=jdbc.queryForMap("select * from confirmation_notification where order_id=?",order.getOrderId());
        assertThat(row.get("notification_status")).isEqualTo("FAILED");assertThat(row.get("last_error")).isEqualTo("INVALID_RECIPIENT");
        assertThat(row.get("recipient_email")).isNull();assertThat(row.get("attempt_count")).isEqualTo(1);assertThat(sends).hasValue(0);
        assertThat(notifications.findDue(100,Instant.now().plusSeconds(120))).doesNotContain(order.getOrderId());
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired TechZoneDatabase database;
    @Autowired CatalogRepository catalog;
    @Autowired CatalogImportRepository imports;
    @Autowired CartRepository carts;
    @Autowired OrderRepository orders;
    @Autowired InventoryRepository inventory;
    @Autowired CheckoutUseCase checkout;
    @Autowired NotificationRepository notifications;
    @Autowired PlatformTransactionManager manager;
    @Autowired DataSource data;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final List<Long> customers=new ArrayList<>();

    long newCart() {
        long id=database.nextId(),cart=database.nextId(); customers.add(id);
        jdbc.update("insert into app_user(user_id,email,created_at,updated_at) values (?,'remediation@example.test',now(),now())",id);
        jdbc.update("insert into customer values (?)",id);
        jdbc.update("insert into user_account values (?,?,'ACTIVE')",id,"remediation-"+id);
        jdbc.update("insert into shopping_cart values (?,?,'OPEN',null,now(),now())",cart,id);
        jdbc.update("insert into cart_item values (?,1,23990000,now(),?,3001)",database.nextId(),cart);
        return cart;
    }
    long owner(long cart) {return jdbc.queryForObject("select customer_id from shopping_cart where cart_id=?",Long.class,cart);}
    ShippingContact contact() {return new ShippingContact(0,"0900000001","Address",null,null,null,null,"VN",null,new FullName(0,"Tester",null,null,null));}
    SalesOrder pending(long cart) {return checkout.checkout(owner(cart),cart,contact(),PaymentMethod.CARD,new BigDecimal("23990000"),UUID.randomUUID().toString()).getOrder();}
    GatewayPaymentResult capture(SalesOrder o) {return new GatewayPaymentResult(0,GatewayPaymentState.CAPTURED,PaymentMethod.CARD,"capture-"+o.getOrderId(),o.getTotalAmount(),Instant.now(),null,null,null);}
    void confirm(SalesOrder o) {checkout.applyPaymentResult(o.getOrderId(),o.getPayments().getFirst().getProviderKey(),capture(o));}

    @AfterEach void cleanup() {
        for(long customer:customers) {
            jdbc.update("""
                update inventory_balance b set available_qty=available_qty+x.q,reserved_qty=reserved_qty-x.q
                from (select r.inventory_balance_id,sum(r.quantity-r.consumed_quantity)::int q from stock_reservation r
                join order_item i using(order_item_id) join sales_order o using(order_id)
                where o.customer_id=? and r.reservation_status='HELD' group by r.inventory_balance_id) x
                where b.inventory_balance_id=x.inventory_balance_id
                """,customer);
            for(String sql:List.of(
                "delete from gateway_payment_result where payment_id in (select payment_id from payment where order_id in (select order_id from sales_order where customer_id=?))",
                "delete from stock_reservation where order_item_id in (select order_item_id from order_item where order_id in (select order_id from sales_order where customer_id=?))",
                "delete from payment where order_id in (select order_id from sales_order where customer_id=?)",
                "delete from full_name where shipping_contact_id in (select shipping_contact_id from shipping_contact where order_id in (select order_id from sales_order where customer_id=?))",
                "delete from shipping_contact where order_id in (select order_id from sales_order where customer_id=?)",
                "delete from order_item where order_id in (select order_id from sales_order where customer_id=?)",
                "delete from sales_order where customer_id=?",
                "delete from cart_item where cart_id in (select cart_id from shopping_cart where customer_id=?)",
                "delete from shopping_cart where customer_id=?","delete from user_account where user_id=?",
                "delete from customer where customer_id=?","delete from app_user where user_id=?")) jdbc.update(sql,customer);
        }
    }

    @Test void utcMappingIgnoresJvmZoneForBothWritesAndReads() {
        long cart=newCart(); long customer=owner(cart);
        Instant expected=Instant.parse("2026-04-01T01:02:03.123456Z");
        var original=TimeZone.getDefault();
        try {
            for(String zone:List.of("UTC","Asia/Ho_Chi_Minh")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                var request=new techzone.domain.discovery.SearchRequest(0,UUID.randomUUID(),"utc-check","","relevance",0,expected,20,null);
                new DiscoveryRepository(database).saveSearchRequest(request);
                assertThat(jdbc.queryForObject("select requested_at::text from search_request where request_id=?",String.class,request.getRequestId().toString())).isEqualTo("2026-04-01 01:02:03.123456");
                jdbc.update("update shopping_cart set created_at=timestamp '2026-04-01 01:02:03.123456' where cart_id=?",cart);
                assertThat(carts.findByCustomerId(customer).getCreatedAt()).isEqualTo(expected);
                jdbc.update("delete from search_request where request_id=?",request.getRequestId().toString());
            }
        } finally {TimeZone.setDefault(original);}
    }

    @Test void conflictingCompatibilityIsRejectedByBothCheckoutAndRecommendations() {
        long cart=newCart(),rule=database.nextId();
        jdbc.update("insert into compatibility_rule values (?,false,'USB_C_DOCK','Conflict',now(),3001,3004)",rule);
        jdbc.update("insert into cart_item values (?,1,2490000,now(),?,3004)",database.nextId(),cart);
        try {
            assertThat(catalog.findApprovedRules(3001)).noneMatch(r->r.getAccessoryVariant().getVariantId()==3004);
            assertThat(catalog.hasRejectedCompatibilityPair(List.of(3001L,3004L))).isTrue();
            assertThatThrownBy(()->checkout.checkout(owner(cart),cart,contact(),PaymentMethod.CARD,new BigDecimal("26480000"),"conflict"))
                .isInstanceOf(CheckoutConflictException.class);
            assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id=?",Integer.class,owner(cart))).isZero();
        } finally {jdbc.update("delete from compatibility_rule where rule_id=?",rule);}
    }

    @Test void capturesWaitingOnEveryCheckoutLockCannotConfirmAfterDeadline() throws Exception {
        for(String target:List.of("order","cart","reservation","balance")) {
            long cart=newCart();var o=pending(cart);
            Instant deadline=Instant.now().plusMillis(900);
            jdbc.update("update stock_reservation set expires_at=? where order_item_id in (select order_item_id from order_item where order_id=?)",UtcJdbc.timestamp(deadline),o.getOrderId());
            try(var pool=Executors.newSingleThreadExecutor();Connection held=data.getConnection()) {
                held.setAutoCommit(false);
                String query=switch(target) {
                    case "order" -> "select order_id from sales_order where order_id="+o.getOrderId()+" for update";
                    case "cart" -> "select cart_id from shopping_cart where cart_id="+cart+" for update";
                    case "reservation" -> "select r.stock_reservation_id from stock_reservation r join order_item i using(order_item_id) where i.order_id="+o.getOrderId()+" for update of r";
                    default -> "select inventory_balance_id from inventory_balance where inventory_balance_id=6001 for update";
                };
                held.createStatement().executeQuery(query).close();
                var started=new CountDownLatch(1);
                var future=pool.submit(()->{started.countDown();return checkout.applyPaymentResult(o.getOrderId(),o.getPayments().getFirst().getProviderKey(),capture(o));});
                assertThat(started.await(2,TimeUnit.SECONDS)).isTrue();
                while(Instant.now().isBefore(deadline.plusMillis(150))) Thread.sleep(20);
                assertThat(future.isDone()).isFalse();held.commit();
                assertThat(future.get(10,TimeUnit.SECONDS).getOrderStatus()).isEqualTo(OrderStatus.PENDING_REVIEW);
                assertThat(jdbc.queryForObject("select count(*) from confirmation_notification where order_id=?",Integer.class,o.getOrderId())).isZero();
            }
        }
    }

    @Test void missingNullAndBlankCheckoutFieldsReturn400WithoutAnyNewRows() throws Exception {
        long cart=newCart();String subject="remediation-"+owner(cart);
        var good=json.readTree("""
          {"shippingContact":{"phoneNumber":"0900000001","addressLine":"Address","countryCode":"VN"},"recipientName":{"displayName":"Tester"},"paymentMethod":"CARD","expectedTotal":23990000}
          """);
        for(String path:List.of("shippingContact","recipientName","paymentMethod","expectedTotal","shippingContact.phoneNumber","shippingContact.addressLine","shippingContact.countryCode","recipientName.displayName")) {
            for(String mode:List.of("missing","null","blank")) {
                var body=good.deepCopy();String[] parts=path.split("\\.");
                var node=(com.fasterxml.jackson.databind.node.ObjectNode)(parts.length==1?body:body.get(parts[0]));String field=parts[parts.length-1];
                if(mode.equals("missing"))node.remove(field);else if(mode.equals("null"))node.putNull(field);else node.put(field,"  ");
                mvc.perform(post("/api/checkout").header("X-TechZone-Test-Subject",subject).header("Idempotency-Key",UUID.randomUUID().toString())
                    .contentType("application/json").content(json.writeValueAsBytes(body))).andExpect(status().isBadRequest());
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id=?",Integer.class,owner(cart))).isZero();
        assertThat(carts.findById(cart).getCartStatus().name()).isEqualTo("OPEN");
    }

    @Test void simultaneousSameHashPreviewsConvergeWithoutAnAbortedTransaction() throws Exception {
        String key="REMEDIATION-"+UUID.randomUUID(),hash="d".repeat(64);var start=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<Long> call=()->{start.await();return imports.savePreview(key,"file:test",hash,Instant.now(),List.of()).batchId();};
            var a=pool.submit(call);var b=pool.submit(call);
            assertThat(a.get(10,TimeUnit.SECONDS)).isEqualTo(b.get(10,TimeUnit.SECONDS));
            assertThat(jdbc.queryForObject("select count(*) from catalog_import_batch where source_key=?",Integer.class,key)).isEqualTo(1);
        } finally {jdbc.update("delete from catalog_import_batch where source_key=?",key);}
    }

    @Test void jsonlAndApiUseTheSameNonblankVerificationEvidence() throws Exception {
        var output=java.nio.file.Files.createTempDirectory("techzone-verification-");
        new TransactionTemplate(manager).execute(tx->{
            try {
                for(var scenario:List.of(
                        List.of("","manufacturer","false"),List.of("   ","manufacturer","false"),
                        List.of("\t\n","manufacturer","false"),List.of("valid CPU","   ","false"),
                        Arrays.asList("valid CPU",null,"false"),
                        List.of("valid CPU","TECHAPI_CC_BY_SA_V1","false"),
                        List.of("valid CPU","manufacturer","true"))) {
                    jdbc.update("update technical_spec set spec_value=?,source=? where technical_spec_id=4003",scenario.get(0),scenario.get(1));
                    boolean expected=Boolean.parseBoolean(scenario.get(2));
                    assertThat(catalog.findTechnicalSpecs(3001).stream().filter(s->s.getId()==4003).findFirst().orElseThrow().hasIntentionalVerification()).isEqualTo(expected);
                    var response=json.readTree(mvc.perform(get("/api/products/2001")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                    var api=response.path("variants").findValues("specifications").stream().flatMap(n->java.util.stream.StreamSupport.stream(n.spliterator(),false)).filter(n->n.path("key").asText().equals("CPU")).findFirst().orElseThrow();
                    assertThat(api.path("verified").asBoolean()).isEqualTo(expected);
                    new FileCatalogIndexAdapter(imports,json,output.toString()).rebuild("TEXT");
                    try(var lines=java.nio.file.Files.lines(output.resolve("text-index.jsonl"))) {
                        var document=lines.map(line->{try{return json.readTree(line);}catch(Exception ex){throw new IllegalStateException(ex);}}).filter(n->n.path("variantId").asLong()==3001).findFirst().orElseThrow();
                        var spec=java.util.stream.StreamSupport.stream(document.path("technicalSpecifications").spliterator(),false).filter(n->n.path("key").asText().equals("CPU")).findFirst().orElseThrow();
                        assertThat(spec.path("verified").isBoolean()).isTrue();
                        assertThat(spec.path("verified").asBoolean()).isEqualTo(expected);
                    }
                }
                for(String key:List.of(" \t ","\tSOURCE_URL\n","\tMODEL\n","\u2003")) {
                    jdbc.update("update technical_spec set spec_key=? where technical_spec_id=4003",key);
                    assertThat(catalog.findTechnicalSpecs(3001).stream().filter(s->s.getId()==4003).findFirst().orElseThrow().hasIntentionalVerification()).isFalse();
                    var response=json.readTree(mvc.perform(get("/api/products/2001")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                    assertThat(response.path("variants").findValues("specifications").stream().flatMap(n->java.util.stream.StreamSupport.stream(n.spliterator(),false)).filter(n->n.path("key").asText().equals(key)).findFirst().orElseThrow().path("verified").asBoolean()).isFalse();
                    new FileCatalogIndexAdapter(imports,json,output.toString()).rebuild("TEXT");
                    assertThat(java.nio.file.Files.readString(output.resolve("text-index.jsonl"))).doesNotContain(json.writeValueAsString(key));
                }
            } catch(Exception ex) {
                throw new IllegalStateException(ex);
            } finally {
                tx.setRollbackOnly();
            }
            return null;
        });
    }

    @Test void allSubtypeFieldsSurviveCatalogCartAndOrderReadBack() {
        new TransactionTemplate(manager).execute(tx->{
        assertThat(jdbc.update("update computer set form_factor='Clamshell',is_workstation=true where product_id=2001")).isEqualTo(1);
        assertThat(jdbc.update("update smartphone set form_factor='Slab' where product_id=2002")).isEqualTo(1);
        long cart=newCart();
        for(long variant:List.of(3003L,3004L,3006L))jdbc.update("insert into cart_item values (?,1,(select coalesce(sale_price,price) from product_variant where variant_id=?),now(),?,?)",database.nextId(),variant,cart,variant);
        var source=carts.findById(cart);
        var order=new SalesOrder(0,null,OrderStatus.PENDING_PAYMENT,source.calculateSubtotal(),BigDecimal.ZERO,Instant.now(),cart,"mapping","v1:mapping",PaymentMethod.CARD,source.getCustomer(),contact());
        order.replaceItems(source.getItems().stream().map(i->new OrderItem(0,1,i.getUnitPriceSnapshot(),BigDecimal.ZERO,order,i.getVariant())).toList());
        orders.save(order);
        var loaded=orders.findById(order.getOrderId());
        for(var item:loaded.getItems()) {
            var a=item.getVariant().getProduct();var b=catalog.findVariantById(item.getVariant().getVariantId()).getProduct();
            assertThat(a).usingRecursiveComparison().isEqualTo(b);
            if(a instanceof Computer c) {assertThat(c.getComputerType()).isEqualTo("Laptop");assertThat(c.getFormFactor()).isEqualTo("Clamshell");assertThat(c.isWorkstation()).isTrue();}
            if(a instanceof Smartphone p) {assertThat(p.getOperatingSystemFamily()).isEqualTo("Android");assertThat(p.getFormFactor()).isEqualTo("Slab");assertThat(p.getBiometricMethods()).containsExactly("fingerprint","face");assertThat(p.getIpRating()).isEqualTo("IP68");}
            if(a instanceof Peripheral p) {assertThat(p.getPeripheralType()).isEqualTo("Dock");assertThat(p.getConnectionTypes()).containsExactly("USB-C");}
            if(a instanceof MobileAccessory p) {assertThat(p.getAccessoryType()).isEqualTo("PhoneCase");assertThat(p.getMaterials()).containsExactly("silicone");}
        }
        assertThat(jdbc.update("update computer set computer_type=null,form_factor=null,is_workstation=false where product_id=2001")).isEqualTo(1);
        assertThat(jdbc.update("update smartphone set operating_system_family=null,form_factor=null,biometric_methods=null,ip_rating=null where product_id=2002")).isEqualTo(1);
        assertThat(jdbc.update("update peripheral set peripheral_type=null,connection_types=null where product_id=2003")).isEqualTo(1);
        assertThat(jdbc.update("update mobile_accessory set accessory_type=null,materials=null where product_id=2005")).isEqualTo(1);
        var cartReload=carts.findById(cart);
        for(var item:orders.findById(order.getOrderId()).getItems()) {
            var product=item.getVariant().getProduct();
            assertThat(product).usingRecursiveComparison().isEqualTo(catalog.findVariantById(item.getVariant().getVariantId()).getProduct());
            assertThat(product).usingRecursiveComparison().isEqualTo(cartReload.getItems().stream().filter(i->i.getVariant().getVariantId()==item.getVariant().getVariantId()).findFirst().orElseThrow().getVariant().getProduct());
            if(product instanceof Computer c) {assertThat(c.getComputerType()).isNull();assertThat(c.getFormFactor()).isNull();assertThat(c.isWorkstation()).isFalse();}
            if(product instanceof Smartphone p) {assertThat(p.getOperatingSystemFamily()).isNull();assertThat(p.getFormFactor()).isNull();assertThat(p.getBiometricMethods()).isNull();assertThat(p.getIpRating()).isNull();}
            if(product instanceof Peripheral p) {assertThat(p.getPeripheralType()).isNull();assertThat(p.getConnectionTypes()).isNull();}
            if(product instanceof MobileAccessory p) {assertThat(p.getAccessoryType()).isNull();assertThat(p.getMaterials()).isNull();}
        }
        tx.setRollbackOnly();return null;
        });
    }

    @Test void confirmationOutboxIsAtomicRetryableAndDeduplicatesAcknowledgementLoss() {
        long cart=newCart();var o=pending(cart);
        new TransactionTemplate(manager).execute(tx->{var pending=orders.findByIdForUpdate(o.getOrderId());pending.confirm();orders.savePaymentOutcome(pending,pending.getPayments().getFirst());tx.setRollbackOnly();return null;});
        assertThat(jdbc.queryForObject("select count(*) from confirmation_notification where order_id=?",Integer.class,o.getOrderId())).isZero();
        confirm(o);confirm(o);
        assertThat(jdbc.queryForObject("select count(*) from confirmation_notification where order_id=?",Integer.class,o.getOrderId())).isEqualTo(1);
        Set<String> inbox=new HashSet<>();var calls=new AtomicInteger();
        NotificationGateway gateway=(key,id,number,email)->{
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(orders.findById(id).getOrderStatus()).isEqualTo(OrderStatus.CONFIRMED);
            inbox.add(key);
            if(calls.getAndIncrement()==0)throw new IllegalStateException("Delivered, acknowledgement lost");
        };
        var dispatcher=new NotificationDispatchUseCase(notifications,orders,gateway,50,1);
        dispatcher.dispatchDue();
        assertThat(jdbc.queryForObject("select notification_status from confirmation_notification where order_id=?",String.class,o.getOrderId())).isEqualTo("PENDING");
        jdbc.update("update confirmation_notification set next_attempt_at=timestamp '2000-01-01' where order_id=?",o.getOrderId());
        dispatcher.dispatchDue();dispatcher.dispatchDue();
        assertThat(inbox).containsExactly("order-confirmed:"+o.getOrderId());
        assertThat(calls).hasValue(2);
        assertThat(jdbc.queryForObject("select notification_status from confirmation_notification where order_id=?",String.class,o.getOrderId())).isEqualTo("SENT");
    }

    @Test void retryRechecksDeadlineAfterTheNotFoundGuardWaitsForAnOrderLock() throws Exception {
        long cart=newCart();var o=pending(cart);var lookupStarted=new CountDownLatch(1);var returnLookup=new CountDownLatch(1);var retries=new AtomicInteger();
        PaymentGateway gateway=new PaymentGateway() {
            public void cancel(String ref) { }
            public GatewayPaymentResult capture(String ref,String key) {return null;}
            public GatewayPaymentResult initiatePayment(long id,BigDecimal amount,String key,PaymentMethod method) {retries.incrementAndGet();return null;}
            public GatewayPaymentResult lookupPayment(long id,String key,PaymentMethod method) {
                lookupStarted.countDown();try {if(!returnLookup.await(10,TimeUnit.SECONDS))throw new AssertionError("lookup timeout");}catch(InterruptedException e){throw new RuntimeException(e);}
                return new GatewayPaymentResult(0,GatewayPaymentState.NOT_FOUND,method,null,null,Instant.now(),null,null,null);
            }
        };
        var recovery=new CheckoutUseCase(orders,inventory,carts,catalog,gateway,manager);
        try(var pool=Executors.newSingleThreadExecutor();var held=data.getConnection()) {
            var future=pool.submit(()->recovery.reconcile(o.getOrderId()));
            assertThat(lookupStarted.await(5,TimeUnit.SECONDS)).isTrue();
            Instant deadline=Instant.now().plusMillis(700);
            jdbc.update("update stock_reservation set expires_at=? where order_item_id in (select order_item_id from order_item where order_id=?)",UtcJdbc.timestamp(deadline),o.getOrderId());
            held.setAutoCommit(false);held.createStatement().executeQuery("select order_id from sales_order where order_id="+o.getOrderId()+" for update").close();
            returnLookup.countDown();
            while(Instant.now().isBefore(deadline.plusMillis(100)))Thread.sleep(20);
            assertThat(future.isDone()).isFalse();held.commit();
            assertThat(future.get(10,TimeUnit.SECONDS).getOrderStatus()).isEqualTo(OrderStatus.PENDING_REVIEW);
            assertThat(retries).hasValue(0);
        }
    }

    @Test void utcDataWrittenInOneJvmCanBeReadByAnotherTimezoneJvm() throws Exception {
        long cart=newCart(),id=owner(cart);
        jdbc.update("delete from cart_item where cart_id=?",cart);jdbc.update("delete from shopping_cart where cart_id=?",cart);
        String url;try(var connection=data.getConnection()){url=connection.getMetaData().getURL();}
        for(String writer:List.of("UTC","Asia/Ho_Chi_Minh")) {
            for(String mode:List.of("write","read")) {
                String zone=mode.equals("write")?writer:(writer.equals("UTC")?"Asia/Ho_Chi_Minh":"UTC");
                var process=startJava(zone,UtcRoundTripProcess.class.getName(),List.of(url,mode,Long.toString(id)));
                try {assertThat(process.waitFor(40,TimeUnit.SECONDS)).isTrue();assertThat(process.exitValue()).isZero();}
                finally {process.destroyForcibly();}
            }
            jdbc.update("delete from shopping_cart where customer_id=?",id);
        }
    }

    @Test void realProcessRestartRecoversCommittedPaymentsExpiryAndNotificationRetry() throws Exception {
        long cart=newCart(),expiredCart=newCart();
        String url;try(var connection=data.getConnection()){url=connection.getMetaData().getURL();}
        int port;try(var socket=new java.net.ServerSocket(0)){port=socket.getLocalPort();}
        var inbox=java.nio.file.Files.createTempDirectory("techzone-confirmation-");
        var common=new ArrayList<>(List.of("--spring.profiles.active=test","--spring.datasource.url="+url,
                "--server.port="+port,"--server.address=127.0.0.1","--techzone.notification.test-inbox="+inbox,
                "--logging.level.root=ERROR","--spring.main.banner-mode=off"));
        Process first=startJava("Asia/Ho_Chi_Minh",TechZoneApplication.class.getName(),append(common,"--techzone.jobs.enabled=false"));
        long order,expiredOrder;
        try {
            awaitServer(port);
            order=httpCheckout(port,owner(cart));expiredOrder=httpCheckout(port,owner(expiredCart));
        } finally {first.destroyForcibly();assertThat(first.waitFor(10,TimeUnit.SECONDS)).isTrue();}
        jdbc.update("update stock_reservation set expires_at=timestamp '2000-01-01' where order_item_id in (select order_item_id from order_item where order_id=?)",expiredOrder);
        var active=append(common,"--techzone.jobs.enabled=true","--techzone.payment.test-gateway.lookup-scenario=SUCCESS",
                "--techzone.reconciliation.delay-ms=100","--techzone.reconciliation.initial-delay-ms=0",
                "--techzone.notification.delay-ms=100","--techzone.notification.initial-delay-ms=0","--techzone.notification.retry-seconds=1");
        Process second=startJava("UTC",TechZoneApplication.class.getName(),append(active,"--techzone.notification.test-fail=true"));
        try {
            await(()->"CONFIRMED".equals(jdbc.queryForObject("select order_status from sales_order where order_id=?",String.class,order)));
            await(()->jdbc.queryForObject("select attempt_count from confirmation_notification where order_id=?",Integer.class,order)>0);
            await(()->"OPEN".equals(jdbc.queryForObject("select cart_status from shopping_cart where cart_id=?",String.class,expiredCart)));
            assertThat(jdbc.queryForObject("select order_status from sales_order where order_id=?",String.class,expiredOrder)).isEqualTo("PENDING_REVIEW");
            assertThat(jdbc.queryForObject("select count(*) from cart_item where cart_id=?",Integer.class,expiredCart)).isEqualTo(1);
        } finally {second.destroyForcibly();assertThat(second.waitFor(10,TimeUnit.SECONDS)).isTrue();}
        Process third=startJava("Asia/Ho_Chi_Minh",TechZoneApplication.class.getName(),active);
        try {
            await(()->"SENT".equals(jdbc.queryForObject("select notification_status from confirmation_notification where order_id=?",String.class,order)));
            assertThat(java.nio.file.Files.readString(inbox.resolve("order-"+order+".txt"))).startsWith("order-confirmed:"+order);
            int attempts=jdbc.queryForObject("select attempt_count from confirmation_notification where order_id=?",Integer.class,order);
            Thread.sleep(350);
            assertThat(jdbc.queryForObject("select attempt_count from confirmation_notification where order_id=?",Integer.class,order)).isEqualTo(attempts);
            try(var files=java.nio.file.Files.list(inbox)){assertThat(files.filter(p->p.getFileName().toString().equals("order-"+order+".txt")).count()).isEqualTo(1);}
            assertThat(jdbc.queryForObject("select count(*) from confirmation_notification where order_id=?",Integer.class,expiredOrder)).isZero();
        } finally {third.destroyForcibly();assertThat(third.waitFor(10,TimeUnit.SECONDS)).isTrue();}
    }

    private static List<String> append(List<String> args,String... more) {var all=new ArrayList<>(args);all.addAll(List.of(more));return all;}
    private Process startJava(String zone,String main,List<String> args) throws Exception {
        String cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        var cmd=new ArrayList<>(List.of(java.nio.file.Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Duser.timezone="+zone,"-cp",cp,main));cmd.addAll(args);
        var log=java.nio.file.Files.createTempFile("techzone-process-",".log");
        var builder=new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile());
        // catalog-cli subprocesses must use the same isolated credentials as this test,
        // including installations with a non-default test password. Never put it in argv.
        builder.environment().put("TECHZONE_DB_USERNAME",System.getenv().getOrDefault("TECHZONE_TEST_DB_USERNAME","techzone"));
        builder.environment().put("TECHZONE_DB_PASSWORD",System.getenv().getOrDefault("TECHZONE_TEST_DB_PASSWORD","techzone"));
        builder.environment().put("DEBUG","false");
        return builder.start();
    }
    private static void await(java.util.function.BooleanSupplier condition) throws Exception {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
        while(System.nanoTime()<until) {if(condition.getAsBoolean())return;Thread.sleep(80);}
        throw new AssertionError("Background recovery did not complete");
    }
    private static void awaitServer(int port) throws Exception {
        await(()->{try{return java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+port+"/")).GET().build(),java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==200;}catch(Exception unavailable){return false;}});
    }
    private long httpCheckout(int port,long owner) throws Exception {
        var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+port+"/api/checkout"))
            .header("Content-Type","application/json").header("X-TechZone-Test-Subject","remediation-"+owner).header("Idempotency-Key",UUID.randomUUID().toString())
            .POST(java.net.http.HttpRequest.BodyPublishers.ofString("""
            {"shippingContact":{"phoneNumber":"0900000001","addressLine":"Address","countryCode":"VN"},"recipientName":{"displayName":"Tester"},"paymentMethod":"CARD","expectedTotal":23990000}
            """)).build();
        var response=java.net.http.HttpClient.newHttpClient().send(request,java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(202);return json.readTree(response.body()).get("orderId").asLong();
    }
}
