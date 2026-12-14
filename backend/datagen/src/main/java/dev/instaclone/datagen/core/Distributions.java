package dev.instaclone.datagen.core;

import java.util.SplittableRandom;

/** Sampling helpers on a given stream (never a shared or unseeded random). */
public final class Distributions {

    private Distributions() {
    }

    public static double normal(SplittableRandom random) {
        // Box-Muller; 1 - u keeps the logarithm away from 0.
        double u = 1.0 - random.nextDouble();
        double v = random.nextDouble();
        return Math.sqrt(-2.0 * Math.log(u)) * Math.cos(2.0 * Math.PI * v);
    }

    /** Log-normal with the given median and shape (sigma of the underlying normal). */
    public static double logNormal(SplittableRandom random, double median, double sigma) {
        return median * Math.exp(sigma * normal(random));
    }

    /** Poisson count; normal approximation above 50, where Knuth's method gets slow. */
    public static int poisson(SplittableRandom random, double mean) {
        if (mean <= 0) {
            return 0;
        }
        if (mean > 50) {
            return (int) Math.max(0, Math.round(mean + Math.sqrt(mean) * normal(random)));
        }
        double limit = Math.exp(-mean);
        double product = random.nextDouble();
        int count = 0;
        while (product > limit) {
            count++;
            product *= random.nextDouble();
        }
        return count;
    }

    /** Index drawn from cumulative weights (ascending, last entry = total). */
    public static int pick(SplittableRandom random, double[] cumulative) {
        double target = random.nextDouble() * cumulative[cumulative.length - 1];
        int low = 0;
        int high = cumulative.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (cumulative[mid] <= target) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /**
     * Walker's alias table: draws an index with probability proportional to its weight in O(1).
     * Built once over all users for the follow graph.
     */
    public static final class Alias {

        private final double[] probability;
        private final int[] alias;

        public Alias(double[] weights) {
            int n = weights.length;
            probability = new double[n];
            alias = new int[n];
            double total = 0;
            for (double w : weights) {
                total += w;
            }
            double[] scaled = new double[n];
            int[] small = new int[n];
            int[] large = new int[n];
            int smallCount = 0;
            int largeCount = 0;
            for (int i = 0; i < n; i++) {
                scaled[i] = weights[i] * n / total;
                if (scaled[i] < 1.0) {
                    small[smallCount++] = i;
                } else {
                    large[largeCount++] = i;
                }
            }
            while (smallCount > 0 && largeCount > 0) {
                int s = small[--smallCount];
                int l = large[--largeCount];
                probability[s] = scaled[s];
                alias[s] = l;
                scaled[l] = scaled[l] + scaled[s] - 1.0;
                if (scaled[l] < 1.0) {
                    small[smallCount++] = l;
                } else {
                    large[largeCount++] = l;
                }
            }
            while (largeCount > 0) {
                probability[large[--largeCount]] = 1.0;
            }
            while (smallCount > 0) {
                probability[small[--smallCount]] = 1.0;
            }
        }

        public int draw(SplittableRandom random) {
            int column = random.nextInt(probability.length);
            return random.nextDouble() < probability[column] ? column : alias[column];
        }
    }
}
