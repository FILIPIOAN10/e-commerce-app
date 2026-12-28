package com.ecommerce.project.service.payment;

import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.StripeObject;

/**
 * Reads the object a Stripe event is about.
 *
 * <p>{@code getObject()} is empty whenever the webhook endpoint's API version is
 * not exactly the one stripe-java was built for, which happens on every SDK
 * upgrade. Treating that as "nothing to do" answered 200 and dropped the event.
 */
public final class StripeEventObjects {

    private StripeEventObjects() {
    }

    /**
     * The event's object, or {@code null} if it is of another type.
     *
     * @throws IllegalStateException the payload cannot be read at all. The webhook
     *         then answers 500, so Stripe keeps the event, retries it and shows it
     *         as failing in its dashboard
     */
    public static <T extends StripeObject> T objectOf(Event event, Class<T> type) {
        EventDataObjectDeserializer deserializer = event.getDataObjectDeserializer();
        StripeObject object = deserializer.getObject().orElseGet(() -> readAcrossVersions(event, deserializer));
        return type.isInstance(object) ? type.cast(object) : null;
    }

    private static StripeObject readAcrossVersions(Event event, EventDataObjectDeserializer deserializer) {
        try {
            return deserializer.deserializeUnsafe();
        } catch (EventDataObjectDeserializationException e) {
            throw new IllegalStateException("Cannot read Stripe event " + event.getId() + " (" + event.getType()
                    + ", API version " + event.getApiVersion() + ")", e);
        }
    }
}
