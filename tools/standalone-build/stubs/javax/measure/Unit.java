package javax.measure;

/** Compile-time stub. */
public interface Unit<Q extends Quantity<Q>> {
    Unit<?> divide(Unit<?> that);
}
