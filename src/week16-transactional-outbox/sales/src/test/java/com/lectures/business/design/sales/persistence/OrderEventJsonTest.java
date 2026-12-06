package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderCancelled;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.domain.OrderShipped;
import com.lectures.business.design.sales.domain.OrderStatus;
import com.lectures.business.design.shared.kernel.Address;
import com.lectures.business.design.shared.kernel.DomainEvent;
import com.lectures.business.design.shared.kernel.Money;
import java.time.LocalDate;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderEventJsonTest {

    private static final OrderId ORDER = OrderId.of(10248);
    private static final CustomerId VINET = CustomerId.of("VINET");

    static Stream<OrderEvent> events() {
        return Stream.of(
                new OrderConfirmed(ORDER, VINET, Money.tl("440.00")),
                new OrderShipped(ORDER, VINET, LocalDate.of(1996, 7, 16),
                        new Address("59 rue de l'Abbaye", "Reims", "51100", "France")),
                new OrderCancelled(ORDER, VINET, OrderStatus.CONFIRMED));
    }

    @ParameterizedTest
    @MethodSource("events")
    @DisplayName("every order event survives the trip to JSON and back")
    void roundTrip(OrderEvent event) {
        String type = OrderEventJson.typeOf(event);

        assertThat(OrderEventJson.fromJson(type, OrderEventJson.toJson(event))).isEqualTo(event);
    }

    @Test
    @DisplayName("the stored format is a contract: plain names and values, no domain types")
    void shippedFormat() {
        OrderEvent shipped = new OrderShipped(ORDER, VINET, LocalDate.of(1996, 7, 16),
                new Address("59 rue de l'Abbaye", "Reims", "51100", "France"));

        assertThat(OrderEventJson.toJson(shipped)).isEqualTo(
                "{\"city\":\"Reims\",\"country\":\"France\",\"customerId\":\"VINET\",\"orderId\":10248,"
                + "\"postalCode\":\"51100\",\"shippedDate\":\"1996-07-16\",\"street\":\"59 rue de l'Abbaye\"}");
    }

    @Test
    @DisplayName("an unknown event type is refused instead of being guessed")
    void unknownType() {
        assertThatThrownBy(() -> OrderEventJson.fromJson("OrderRefunded", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("OrderRefunded");
    }

    @Test
    @DisplayName("only order events have an outbox format")
    void otherEventsAreRefused() {
        DomainEvent stranger = new DomainEvent() {
        };

        assertThatThrownBy(() -> OrderEventJson.orderEvent(stranger))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
