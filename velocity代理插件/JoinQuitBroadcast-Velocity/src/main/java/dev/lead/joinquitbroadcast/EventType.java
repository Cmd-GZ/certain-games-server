package dev.lead.joinquitbroadcast;

/** Wire type of a forwarded join/quit/switch event. */
enum EventType {
    JOIN(1),
    QUIT(2),
    /** A backend switch: tells the backend to cancel its local fallback, never displayed. */
    SWITCH(3);

    final byte id;

    EventType(int id) {
        this.id = (byte) id;
    }
}
