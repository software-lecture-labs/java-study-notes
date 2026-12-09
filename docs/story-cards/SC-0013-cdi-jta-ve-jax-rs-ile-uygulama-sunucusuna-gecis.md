---
id: SC-0013
title: CDI, JTA ve JAX-RS ile Uygulama Sunucusuna Geçiş
category: Enterprise Infrastructure & Runtime
tags:
  - jakarta-ee
  - cdi
  - jta
  - jax-rs
  - microprofile-config
  - payara-micro
  - transaction-boundary
related_chapters:
  - java-chapter-14.md
---

# CDI, JTA ve JAX-RS ile Uygulama Sunucusuna Geçiş

- **Category:** Enterprise Infrastructure & Runtime
- **Tags:** `jakarta-ee` `cdi` `jta` `jax-rs` `microprofile-config` `payara-micro` `transaction-boundary`

---

## Hikaye

Son dört bölüm boyunca altyapının tüm parçalarını bilerek manuel geliştirdik. Özetlersek;

- [Uygulama servisleri ve manuel DI hikayesinde](SC-0009-uygulama-servisleri-ve-manuel-di.md) tüm `new` çağrılarını `SalesModule` içine dizdik.
- [Domain Events hikayesinde](SC-0010-domain-events-ve-observer-deseni.md) `InProcessEventPublisher` abonelik listesini kendimiz kurduk.
- [Persistence Boundary hikayesinde](SC-0011-persistence-boundary-jdbc-ve-flyway.md) her repository metodunda `setAutoCommit(false)/ commit()` yönettik.
- [HTTP Boundary hikayesinde](SC-0012-http-boundary-dto-validasyon-ve-hata-sozlesmeleri.md) JDK `HttpServer` üzerinde regex routing, JSON dönüşümü ve hata yakalamayı elle kodladık.

Bu kadar zahmetin sadece tek bir amacı vardı; Bir **Uygulama Sunucusunun *(Application Server - Payara Micro)*** bizim yerimize arka planda neleri otomatikleştirdiğini çıplak gözle görebilmek. Normal şartlarda standart bir **WAR** *(Web Application Archive)* paketine geçip bu altyapı yükünü **Jakarta EE** ve **MicroProfile** bileşenlerine devrederiz.

1. **CDI (`@ApplicationScoped`, `@Inject`, `@Produces`):** Devasa `SalesModule` sınıfı küçülüp yalnızca framework dışı kalan `Clock` ve `OrderFactory` gibi nesneleri üreten ince bir `SalesWiring` sınıfına dönüşür. Geri kalan tüm bağlantıları CDI otomatik kurar.
2. **JTA (`@Transactional`):** Transaction sınırı repository'den çıkarılıp **use case** sınırına (`OrderService`) taşınır. Artık tek bir `OrderService` metodu içindeki tüm veritabanı ve olay adımları tek bir JTA transaction'ı altında toplanır.
3. **CDI Events (`Event<T>`, `@Observes`):** Manuel yazdığımız `InProcessEventPublisher` yerini CDI'ın olay mekanizmasına bırakır. Hatta `@Observes(during = TransactionPhase.AFTER_SUCCESS)` ile olayların yalnızca transaction başarıyla commit edildikten sonra dinleyicilere ulaşması da sağlanabilir.
4. **JAX-RS ve JSON-B:** Regex tabanlı HTTP sunucusu yerine `@Path`, `@POST`, `@Valid` ve `ExceptionMapper<T>` (`@Provider`) sınıfları gelir.

**Kritik nokta şudur:** Tüm bu geçiş sırasında **`sales.domain` ve `shared-kernel` paketlerine tek bir Jakarta EE anotasyonu bile eklenmez** *(domain framework bağımsızdır)*.

### Repoda Nerede?

* `week14-application-server` içinde:
  * `app` modülü JAR yerine **WAR** (`sales.war`) çıktısı üretir ve **Payara Micro** üzerinde çalışır.
  * `app.SalesWiring`: `@DataSourceDefinition` + **MicroProfile Config** (`${MPCONFIG=...}`) ile PostgreSQL bağlantısını tanımlar; `@Produces` ile `DataSource`, `Clock` ve `OrderFactory` üretir.
  * `app.SalesStartup`: Uygulama açılışında (`@Observes Startup`) Flyway migration'larını çalıştırır.
  * `sales.application.OrderService`: `@ApplicationScoped` ve `@Transactional` ile işaretlenir; `protected OrderService()` yapıcısı CDI proxy üretimi için eklenir.
  * `sales.application.CdiDomainEventPublisher`: `jakarta.enterprise.event.Event` üzerinden olay yayınlar; `ShipmentNotificationHandler` ise `@Observes` ile dinler.
  * `sales.rest`: `OrderResource` (`@Path`), `FailureMapper` (`ExceptionMapper<Throwable>`), `ConstraintViolationMapper` ve `JsonbConfiguration` yer alır.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Altyapı Kodundan Kurtuluş:** Bağlantı havuzu *(connection pool)*, JSON serileştirme, HTTP routing, `commit`/`rollback` ve bean yaşam döngüsü sunucuya devredilir ve ekip yalnızca iş değerine *(business value)* odaklanır.
- **Doğru Transaction Sınırı:** `@Transactional` sayesinde transaction repository metodunda değil `OrderService` *(use case)* düzeyinde açılıp kapanır. Birden fazla repository aynı transaction'ı paylaşır.
- **Standartlara Bağlılık *(Vendor Neutrality)*:** Kod doğrudan Payara uygulama sunucusuna özgü API'lere değil Jakarta EE spesifikasyonlarına (`CDI`, `JTA`, `JAX-RS`, `JSON-B`) yazılır. Böylece başka bir Jakarta EE sunucusuna *(WildFly, Open Liberty)* taşınabilir.
- **Temiz Domain Koruması:** `Order` ve `Customer` sınıfları framework'ten habersiz yaşamaya devam eder.

### Eksileri *(Cons)*
- **Görünmez Sihir *(Magic / Indirection)*:** `@Transactional` ve CDI proxy'leri arka planda bytecode/proxy katmanı ekler. Örneğin aynı sınıf içi (`this.method()`) çağrılarda interceptor'ların devreye girmemesi gibi sinsi tuzaklar ortaya çıkar.
- **CDI Proxy Kısıtları:** `@ApplicationScoped` veya `@Transactional` sınıflar `final` olamaz ve parametresiz (`protected`) bir yapıcı gerektirir. Dolayısıyla `public final class OrderService` tasarımından ufak bir taviz verilmesi gerekir.
- **Test Kurulumu Değişir:** Saf birim testleri (örneğin `OrderServiceTest`), `new OrderService(...)` ile çalışmaya devam ederken, HTTP ve JTA davranışlarını doğrulamak için entegrasyon testleri veya JAX-RS mock testleri gerekir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Framework Anotasyonlarını Domain'e Sızdırmak:** `Order` veya `OrderFactory` içine `@ApplicationScoped` ya da `@Inject` koymak. Domain nesneleri yaşam döngüsünü container'a devretmemelidir. Gerektiğinde `SalesWiring` içinde `@Produces` ile bağlanmalıdır.
- **Transaction Sınırını Repository'de Bırakmak:** `@Transactional` anotasyonunu `OrderService` yerine yalnızca `JdbcOrderRepository.save` üzerinde tutmak. İki farklı repository'yi güncelleyen bir use case'de biri başarılı olup diğeri hata verirse veri tutarsızlığı oluşur.
- **Şifre ve Bağlantı Bilgilerini Koda Gömmek:** Veritabanı URL ve şifrelerini sınıf içine sabit yazmak yerine **MicroProfile Config** (`MPCONFIG` / ortam değişkenleri) üzerinden dışarıdan almak gerekir.

---

## Öğrenciler İçin Düşündürücü Soru

> `OrderService` sınıfı önceki haftalarda `public final class` olarak kullanıldı. Bölüm 14'te ise CDI proxy'nin üretilebilmesi için `final` anahtar kelimesini kaldırdık ve `protected OrderService() {}` yapıcı metodunu ekledik. Bu sizce mimari açıdan kabul edilebilir bir taviz midir? Eğer `OrderService` sınıfına hiç dokunmak istemeseydik, CDI ve JTA sınırını nerede ve nasıl kurardınız?

---

## Kaynaklar

1. **Resmi Spesifikasyon:** Eclipse Foundation — *Jakarta EE Platform 11* *(CDI, JTA, Jakarta REST, JSON-B)*  
   https://jakarta.ee/specifications/platform/11/
2. **Repo İçi İlgili Notlar:**
   - [Bölüm 14: Uygulama Sunucusuna Geçiş: CDI, JTA ve JAX-RS ile Payara Micro](../../java-chapter-14.md)
   - [ADR-0003: Modül ve Paket Bağımlılıklarının Yönü](../adr/ADR-0003.md)
