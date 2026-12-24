package com.example.mymod.brain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side singleton running a decimated MaleCNS LIF network. The network
 * is loaded off the server thread and stepped exactly once per server tick.
 */
public final class FlyBrain {
    private static final Logger LOGGER = LoggerFactory.getLogger("mymod-flybrain");
    private static final FlyBrain INSTANCE = new FlyBrain();

    public static final double DT_MS = 5.0;
    public static final int STEPS_PER_TICK = 10;
    public static final float REST_MV = -52.0f;
    public static final float THRESHOLD_MV = -45.0f;
    public static final float TAU_MS = 20.0f;
    public static final int REFRACTORY_STEPS = 50;
    public static final int MAX_PROPAGATED_SPIKES_PER_STEP = 50000;
    public static final float EMA_TAU_MS = 80.0f;

    public static final float WALKING_GAIN_MM_S = 8.0f;
    public static final float YAW_GAIN_RAD_S = 3.8f;

    public static final float PULSE_INITIAL_HZ = 180.0f;
    public static final float DEFAULT_PULSE_HOLD_MS = 80.0f;
    public static final float DEFAULT_PULSE_DECAY_TAU_MS = 180.0f;
    public static final float DEFAULT_PULSE_MAX_MS = 1000.0f;
    public static final float PULSE_RATE_FLOOR_HZ = 1.0f;
    public static final float TURN_PULSE_HOLD_MS = 650.0f;
    public static final float TURN_PULSE_DECAY_TAU_MS = 220.0f;
    public static final float TURN_PULSE_MAX_MS = 2500.0f;

    private static final float LEAK_DECAY = (float) Math.exp(-DT_MS / TAU_MS);
    private static final float EMA_DECAY = (float) Math.exp(-DT_MS / EMA_TAU_MS);
    private static final float EMA_IMPULSE = (1.0f - EMA_DECAY) * (1000.0f / (float) DT_MS);

    private Random random = new Random(1L);

    private volatile boolean loaded;
    private volatile boolean loading;
    private volatile boolean failed;
    private volatile String failureMessage = "";
    private volatile FlyBrainData data;

    private float[] membrane;
    private byte[] refractory;
    private float[] pspCurrent;
    private float[] pspNext;
    private float[] ema;
    private int[] spiking;
    private boolean[] stimulated;
    private int[][] presetStimuli;

    private long tickCount;
    private int lastSpikeCount;
    private long cappedSteps;

    private boolean pulseActive;
    private Preset activePreset;
    private float pulseElapsedMs;

    public enum Preset {
        WALK,
        LEFT,
        RIGHT,
        FLY
    }

    private FlyBrain() {
    }

    public static FlyBrain get() {
        return INSTANCE;
    }

    public void loadAsync() {
        if (loaded || loading || failed) {
            return;
        }
        synchronized (this) {
            if (loaded || loading || failed) {
                return;
            }
            loading = true;
        }

        CompletableFuture.supplyAsync(() -> {
            try {
                return FlyBrainData.load();
            } catch (Throwable throwable) {
                throw new CompletionException(throwable);
            }
        }).whenComplete((result, error) -> {
            if (error != null) {
                Throwable cause = error instanceof CompletionException && error.getCause() != null
                        ? error.getCause()
                        : error;
                failureMessage = cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage());
                failed = true;
                loading = false;
                LOGGER.error("Fly brain failed to load permanently; neural simulation is disabled", cause);
                return;
            }

            int count = result.neuronCount;
            float[] initialMembrane = new float[count];
            Arrays.fill(initialMembrane, REST_MV);
            // Seeded, tiny deterministic jitter avoids a perfectly identical initial state.
            for (int i = 0; i < count; i++) {
                initialMembrane[i] += (random.nextFloat() - 0.5f) * 0.01f;
            }

            this.membrane = initialMembrane;
            this.refractory = new byte[count];
            this.pspCurrent = new float[count];
            this.pspNext = new float[count];
            this.ema = new float[count];
            this.spiking = new int[count];
            this.stimulated = new boolean[count];
            this.presetStimuli = new int[Preset.values().length][];
            this.presetStimuli[Preset.WALK.ordinal()] = concat(result.lc9Left, result.lc9Right);
            this.presetStimuli[Preset.LEFT.ordinal()] = concat(result.lc9Left, result.dna02Left);
            this.presetStimuli[Preset.RIGHT.ordinal()] = concat(result.lc9Right, result.dna02Right);
            this.presetStimuli[Preset.FLY.ordinal()] = concat(result.lc4Left, result.lc4Right);
            this.pulseActive = false;
            this.activePreset = null;
            this.pulseElapsedMs = 0.0f;
            this.lastSpikeCount = 0;
            this.cappedSteps = 0L;
            this.data = result;
            this.loaded = true;
            this.loading = false;
            LOGGER.info("Fly brain simulation ready: {} neurons, {} propagated edges",
                    result.neuronCount, result.outTargets.length);
        });
    }

    public boolean isLoaded() {
        return loaded;
    }

    public boolean isLoading() {
        return loading;
    }

    public boolean isFailed() {
        return failed;
    }

    public String getFailureMessage() {
        return failureMessage;
    }

    public int getNeuronCount() {
        FlyBrainData current = this.data;
        return current == null ? 0 : current.neuronCount;
    }

    public int getEdgeCount() {
        FlyBrainData current = this.data;
        return current == null ? 0 : current.outTargets.length;
    }

    public long getTickCount() {
        return tickCount;
    }

    public int getLastSpikeCount() {
        return lastSpikeCount;
    }

    public boolean applyPreset(Preset preset) {
        if (!loaded || preset == null || stimulated == null) {
            return false;
        }
        this.activePreset = preset;
        this.pulseActive = true;
        this.pulseElapsedMs = 0.0f;
        Arrays.fill(this.stimulated, false);
        int[] targets = this.presetStimuli[preset.ordinal()];
        if (targets != null) {
            for (int index : targets) {
                this.stimulated[index] = true;
            }
        }
        return true;
    }

    public void reset() {
        if (!loaded) {
            return;
        }
        random = new Random(1L);
        int count = membrane.length;
        for (int i = 0; i < count; i++) {
            membrane[i] = REST_MV + (random.nextFloat() - 0.5f) * 0.01f;
        }
        Arrays.fill(refractory, (byte) 0);
        Arrays.fill(pspCurrent, 0.0f);
        Arrays.fill(pspNext, 0.0f);
        Arrays.fill(ema, 0.0f);
        Arrays.fill(stimulated, false);
        pulseActive = false;
        activePreset = null;
        pulseElapsedMs = 0.0f;
        tickCount = 0L;
        lastSpikeCount = 0;
        cappedSteps = 0L;
    }

    public void tick() {
        if (!loaded || failed) {
            return;
        }
        FlyBrainData current = this.data;
        if (current == null) {
            return;
        }
        int tickSpikes = 0;
        for (int step = 0; step < STEPS_PER_TICK; step++) {
            tickSpikes += step(current);
        }
        lastSpikeCount = tickSpikes;
        tickCount++;
        if (cappedSteps > 0L && tickCount % 100L == 0L) {
            LOGGER.warn("Fly brain propagation cap hit {} times (last tick: {} spikes)",
                    cappedSteps, lastSpikeCount);
        }
    }

    private int step(FlyBrainData current) {
        float externalRateHz = 0.0f;
        if (pulseActive && activePreset != null) {
            float elapsed = pulseElapsedMs;
            float maximumMs = maximumMsFor(activePreset);
            if (elapsed >= maximumMs) {
                pulseActive = false;
                Arrays.fill(stimulated, false);
            } else {
                float holdMs = holdMsFor(activePreset);
                if (elapsed <= holdMs) {
                    externalRateHz = PULSE_INITIAL_HZ;
                } else {
                    float decayTauMs = decayTauMsFor(activePreset);
                    externalRateHz = Math.max(
                            PULSE_RATE_FLOOR_HZ,
                            PULSE_INITIAL_HZ * (float) Math.exp(-(elapsed - holdMs) / decayTauMs)
                    );
                }
                pulseElapsedMs = elapsed + (float) DT_MS;
            }
        }

        float externalProbability = Math.min(1.0f, externalRateHz * (float) DT_MS / 1000.0f);
        int neuronCount = current.neuronCount;
        int spikes = 0;

        for (int i = 0; i < neuronCount; i++) {
            ema[i] *= EMA_DECAY;

            if (refractory[i] > 0) {
                refractory[i]--;
                membrane[i] = REST_MV;
                continue;
            }

            float voltage = REST_MV + (membrane[i] - REST_MV) * LEAK_DECAY + pspCurrent[i];
            membrane[i] = voltage;

            boolean externalSpike = false;
            if (externalProbability > 0.0f && stimulated[i] && random.nextDouble() < externalProbability) {
                externalSpike = true;
            }

            if (externalSpike || voltage >= THRESHOLD_MV) {
                membrane[i] = REST_MV;
                refractory[i] = (byte) REFRACTORY_STEPS;
                ema[i] += EMA_IMPULSE;
                spiking[spikes++] = i;
            }
        }

        int propagated = 0;
        boolean capped = false;
        for (int s = 0; s < spikes; s++) {
            int source = spiking[s];
            int start = current.outOffsets[source];
            int end = current.outOffsets[source + 1];
            int remaining = MAX_PROPAGATED_SPIKES_PER_STEP - propagated;
            if (end - start > remaining) {
                end = start + remaining;
                capped = true;
            }
            for (int edge = start; edge < end; edge++) {
                int target = current.outTargets[edge];
                pspNext[target] += current.outWeights[edge];
            }
            propagated += end - start;
            if (capped) {
                break;
            }
        }
        if (capped) {
            cappedSteps++;
        }

        // One-step synaptic delay: what was accumulated into pspNext becomes the
        // input for the next 5 ms step; the old current buffer is recycled and cleared.
        float[] oldCurrent = pspCurrent;
        pspCurrent = pspNext;
        pspNext = oldCurrent;
        Arrays.fill(pspNext, 0.0f);
        return spikes;
    }

    public float getWalkLeftHz() {
        return averageRate(loaded && data != null ? data.walkLeft : null);
    }

    public float getWalkRightHz() {
        return averageRate(loaded && data != null ? data.walkRight : null);
    }

    public float getTurnLeftHz() {
        return averageRate(loaded && data != null ? data.turnLeft : null);
    }

    public float getTurnRightHz() {
        return averageRate(loaded && data != null ? data.turnRight : null);
    }

    public float getEscapeHz() {
        return averageRate(loaded && data != null ? data.escape : null);
    }

    public float getMdnHz() {
        return averageRate(loaded && data != null ? data.mdn : null);
    }

    public float getWalkHz() {
        return 0.5f * (getWalkLeftHz() + getWalkRightHz());
    }

    public float getTurnBiasHz() {
        return getTurnRightHz() - getTurnLeftHz();
    }

    public String status() {
        if (failed) {
            return "Fly brain: FAILED (" + failureMessage + ")";
        }
        if (!loaded) {
            return "Fly brain: " + (loading ? "loading..." : "not loaded");
        }
        FlyBrainData current = this.data;
        String preset = pulseActive && activePreset != null
                ? activePreset.name() + " t=" + Math.round(pulseElapsedMs) + "ms"
                : "idle";
        return String.format(
                Locale.ROOT,
                "Fly brain: neurons=%d edges=%d preset=%s walkL=%.1fHz walkR=%.1fHz "
                        + "turnL=%.1fHz turnR=%.1fHz escape=%.1fHz mdn=%.1fHz spikes=%d tick=%d",
                current.neuronCount,
                current.outTargets.length,
                preset,
                getWalkLeftHz(),
                getWalkRightHz(),
                getTurnLeftHz(),
                getTurnRightHz(),
                getEscapeHz(),
                getMdnHz(),
                lastSpikeCount,
                tickCount
        );
    }

    private float averageRate(int[] group) {
        if (!loaded || group == null || group.length == 0 || ema == null) {
            return 0.0f;
        }
        float[] rates = this.ema;
        float sum = 0.0f;
        for (int index : group) {
            sum += rates[index];
        }
        return sum / group.length;
    }

    private static float holdMsFor(Preset preset) {
        return preset == Preset.LEFT || preset == Preset.RIGHT
                ? TURN_PULSE_HOLD_MS
                : DEFAULT_PULSE_HOLD_MS;
    }

    private static float decayTauMsFor(Preset preset) {
        return preset == Preset.LEFT || preset == Preset.RIGHT
                ? TURN_PULSE_DECAY_TAU_MS
                : DEFAULT_PULSE_DECAY_TAU_MS;
    }

    private static float maximumMsFor(Preset preset) {
        return preset == Preset.LEFT || preset == Preset.RIGHT
                ? TURN_PULSE_MAX_MS
                : DEFAULT_PULSE_MAX_MS;
    }

    private static int[] concat(int[] first, int[] second) {
        int[] result = new int[first.length + second.length];
        System.arraycopy(first, 0, result, 0, first.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }
}
