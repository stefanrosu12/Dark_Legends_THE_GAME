package ro.legends;

public class RateLimiter {
    private final double capacity;
    private final double refillPerSecond;

    private double tokens;
    private long lastRefillNanos;

    public RateLimiter(double capacity, double refillPerSecond){
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
        this.tokens = capacity;
        this.lastRefillNanos = System.nanoTime();
    }

    public synchronized  boolean tryAcquire(){
        long now = System.nanoTime();
        double elapsedSeconds = (now - lastRefillNanos) / 1_000_000_000.0;
        lastRefillNanos = now;

        tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);

        if(tokens >= 1.0){
            tokens -= 1.0;
            return true;
        } else {
            return false;
        }
    }
}
