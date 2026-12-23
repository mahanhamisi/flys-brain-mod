package com.example.mymod.brain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the bundled MaleCNS neuron metadata and incoming CSR graph, then builds
 * the decimated, sparse outgoing graph used by {@link FlyBrain}.
 */
public final class FlyBrainData {
    private static final Logger LOGGER = LoggerFactory.getLogger("mymod-flybrain");
    private static final String DATA_DIR = "assets/mymod/flybrain/data/";

    private static final int MIN_BFS_EDGE_COUNT = 10;
    private static final int MAX_BFS_DEPTH = 2;
    private static final float SYNAPSE_WEIGHT_MV = 0.275f;
    private static final float MAX_EDGE_WEIGHT_MV = 20.0f;

    private static final int SIDE_LEFT = 1;
    private static final int SIDE_RIGHT = 2;
    private static final int SIDE_BOTH = SIDE_LEFT | SIDE_RIGHT;

    private static final Set<String> READOUT_TYPES = Set.of(
            "DNp01", "DNa02", "DNa11", "DNp09", "DNg100", "DNg97", "DNg13", "MDN"
    );
    private static final Set<String> WALK_TYPES = Set.of("DNp09", "DNg100", "DNg97");
    private static final Set<String> TURN_TYPES = Set.of("DNa02", "DNa11", "DNg13");
    private static final Set<String> ESCAPE_TYPES = Set.of("DNp01");
    private static final Set<String> MDN_TYPES = Set.of("MDN");
    private static final Set<String> LC9_TYPES = Set.of("LC9");
    private static final Set<String> LC4_TYPES = Set.of("LC4");
    private static final Set<String> DNA02_TYPES = Set.of("DNa02");

    public final int neuronCount;
    public final int[] outOffsets;
    public final int[] outTargets;
    public final float[] outWeights;

    public final int[] walkLeft;
    public final int[] walkRight;
    public final int[] turnLeft;
    public final int[] turnRight;
    public final int[] escape;
    public final int[] mdn;

    public final int[] lc9Left;
    public final int[] lc9Right;
    public final int[] lc4Left;
    public final int[] lc4Right;
    public final int[] dna02Left;
    public final int[] dna02Right;

    private FlyBrainData(
            int neuronCount,
            int[] outOffsets,
            int[] outTargets,
            float[] outWeights,
            int[] walkLeft,
            int[] walkRight,
            int[] turnLeft,
            int[] turnRight,
            int[] escape,
            int[] mdn,
            int[] lc9Left,
            int[] lc9Right,
            int[] lc4Left,
            int[] lc4Right,
            int[] dna02Left,
            int[] dna02Right
    ) {
        this.neuronCount = neuronCount;
        this.outOffsets = outOffsets;
        this.outTargets = outTargets;
        this.outWeights = outWeights;
        this.walkLeft = walkLeft;
        this.walkRight = walkRight;
        this.turnLeft = turnLeft;
        this.turnRight = turnRight;
        this.escape = escape;
        this.mdn = mdn;
        this.lc9Left = lc9Left;
        this.lc9Right = lc9Right;
        this.lc4Left = lc4Left;
        this.lc4Right = lc4Right;
        this.dna02Left = dna02Left;
        this.dna02Right = dna02Right;
    }

    public static FlyBrainData load() throws IOException {
        JsonObject manifest = readManifest();

        int totalNeurons = getInt(manifest, "neurons");
        int totalEdges = getInt(manifest, "edges");
        if (totalNeurons <= 0 || totalEdges <= 0) {
            throw new IOException("Invalid manifest counts: neurons=" + totalNeurons + ", edges=" + totalEdges);
        }
        if (totalNeurons != 166700 || totalEdges != 25582938) {
            LOGGER.warn("Unexpected MaleCNS dataset size: neurons={}, edges={} (expected 166700 / 25582938)",
                    totalNeurons, totalEdges);
        }

        String metadataFile = getString(manifest, "metadata");
        JsonObject offsetsArray = findArray(manifest, "offsets");
        JsonObject sourcesArray = findArray(manifest, "sources");
        JsonObject countsArray = findArray(manifest, "counts");

        int offsetsLength = getInt(offsetsArray, "length");
        int sourcesLength = getInt(sourcesArray, "length");
        int countsLength = getInt(countsArray, "length");
        if (offsetsLength != totalNeurons + 1) {
            throw new IOException("offsets length " + offsetsLength + " does not match neurons+1=" + (totalNeurons + 1));
        }
        if (sourcesLength != totalEdges || countsLength != totalEdges) {
            throw new IOException("sources/counts length does not match edges=" + totalEdges);
        }

        LOGGER.info("Loading MaleCNS fly brain: manifest neurons={}, edges={}", totalNeurons, totalEdges);

        int[] offsets = readIntArray(offsetsArray, "offsets");
        int[] sources = readIntArray(sourcesArray, "sources");
        char[] counts = readCountsArray(countsArray, "counts");

        if (offsets[0] != 0 || offsets[totalNeurons] != totalEdges) {
            throw new IOException("Invalid CSR offsets endpoints: first=" + offsets[0]
                    + ", last=" + offsets[totalNeurons] + ", expected edges=" + totalEdges);
        }
        for (int i = 0; i < totalNeurons; i++) {
            if (offsets[i] < 0 || offsets[i] > offsets[i + 1] || offsets[i + 1] > totalEdges) {
                throw new IOException("Non-monotonic CSR offsets at target " + i);
            }
        }
        for (int i = 0; i < totalEdges; i++) {
            int source = sources[i];
            if (source < 0 || source >= totalNeurons) {
                throw new IOException("Source neuron index out of range at edge " + i + ": " + source);
            }
        }

        NeuronTable table = readNeurons(metadataFile, totalNeurons);

        // Decimation: readout neurons are depth 0; walk upstream at most two hops
        // and only follow incoming edges with at least MIN_BFS_EDGE_COUNT synapses.
        boolean[] included = new boolean[totalNeurons];
        byte[] depth = new byte[totalNeurons];
        int[] queue = new int[totalNeurons];
        int head = 0;
        int tail = 0;

        for (int i = 0; i < totalNeurons; i++) {
            if (table.isReadout(i)) {
                included[i] = true;
                depth[i] = 0;
                queue[tail++] = i;
            }
        }
        int seedCount = tail;
        if (seedCount == 0) {
            throw new IOException("No readout neurons found in neuron metadata");
        }

        while (head < tail) {
            int target = queue[head++];
            int targetDepth = depth[target];
            if (targetDepth >= MAX_BFS_DEPTH) {
                continue;
            }

            int start = offsets[target];
            int end = offsets[target + 1];
            for (int j = start; j < end; j++) {
                if (counts[j] < MIN_BFS_EDGE_COUNT) {
                    continue;
                }
                int source = sources[j];
                if (!included[source]) {
                    included[source] = true;
                    depth[source] = (byte) (targetDepth + 1);
                    queue[tail++] = source;
                }
            }
        }
        int bfsSelected = tail;

        int forcedLcCount = 0;
        int forcedExtra = 0;
        for (int i = 0; i < totalNeurons; i++) {
            if (table.isLc9OrLc4(i)) {
                forcedLcCount++;
                if (!included[i]) {
                    included[i] = true;
                    forcedExtra++;
                }
            }
        }
        if (forcedLcCount == 0) {
            throw new IOException("No LC9/LC4 neurons found in neuron metadata");
        }

        int[] globalToLocal = new int[totalNeurons];
        Arrays.fill(globalToLocal, -1);
        int neuronCount = 0;
        for (int i = 0; i < totalNeurons; i++) {
            if (included[i]) {
                globalToLocal[i] = neuronCount++;
            }
        }
        if (neuronCount != bfsSelected + forcedExtra) {
            throw new IOException("Internal neuron count mismatch: " + neuronCount + " vs "
                    + (bfsSelected + forcedExtra));
        }

        int[] localToGlobal = new int[neuronCount];
        for (int i = 0; i < totalNeurons; i++) {
            int local = globalToLocal[i];
            if (local >= 0) {
                localToGlobal[local] = i;
            }
        }

        int[] walkLeft = collect(table, globalToLocal, WALK_TYPES, SIDE_LEFT);
        int[] walkRight = collect(table, globalToLocal, WALK_TYPES, SIDE_RIGHT);
        int[] turnLeft = collect(table, globalToLocal, TURN_TYPES, SIDE_LEFT);
        int[] turnRight = collect(table, globalToLocal, TURN_TYPES, SIDE_RIGHT);
        int[] escape = collect(table, globalToLocal, ESCAPE_TYPES, SIDE_BOTH);
        int[] mdn = collect(table, globalToLocal, MDN_TYPES, SIDE_BOTH);

        int[] lc9Left = collect(table, globalToLocal, LC9_TYPES, SIDE_LEFT);
        int[] lc9Right = collect(table, globalToLocal, LC9_TYPES, SIDE_RIGHT);
        int[] lc4Left = collect(table, globalToLocal, LC4_TYPES, SIDE_LEFT);
        int[] lc4Right = collect(table, globalToLocal, LC4_TYPES, SIDE_RIGHT);
        int[] dna02Left = collect(table, globalToLocal, DNA02_TYPES, SIDE_LEFT);
        int[] dna02Right = collect(table, globalToLocal, DNA02_TYPES, SIDE_RIGHT);

        requireGroup("walkLeft", walkLeft);
        requireGroup("walkRight", walkRight);
        requireGroup("turnLeft", turnLeft);
        requireGroup("turnRight", turnRight);
        requireGroup("escape", escape);
        requireGroup("LC9-L", lc9Left);
        requireGroup("LC9-R", lc9Right);
        requireGroup("LC4-L", lc4Left);
        requireGroup("LC4-R", lc4Right);
        requireGroup("DNa02-L", dna02Left);
        requireGroup("DNa02-R", dna02Right);

        // Build the induced subgraph over included neurons. Edges with zero fast
        // sign cannot carry a PSP and are counted but dropped.
        int[] outDegree = new int[neuronCount];
        long inducedEdges = 0L;
        long droppedZeroSign = 0L;

        for (int targetLocal = 0; targetLocal < neuronCount; targetLocal++) {
            int targetGlobal = localToGlobal[targetLocal];
            int start = offsets[targetGlobal];
            int end = offsets[targetGlobal + 1];
            for (int j = start; j < end; j++) {
                int sourceGlobal = sources[j];
                int sourceLocal = globalToLocal[sourceGlobal];
                if (sourceLocal >= 0) {
                    inducedEdges++;
                    if (table.sign(sourceGlobal) == 0) {
                        droppedZeroSign++;
                    } else {
                        outDegree[sourceLocal]++;
                    }
                }
            }
        }

        int[] outOffsets = new int[neuronCount + 1];
        long keptLong = 0L;
        for (int i = 0; i < neuronCount; i++) {
            keptLong += outDegree[i];
            if (keptLong > Integer.MAX_VALUE) {
                throw new IOException("Too many retained edges: " + keptLong);
            }
            outOffsets[i + 1] = (int) keptLong;
        }
        int kept = outOffsets[neuronCount];
        if (kept <= 0 || kept > totalEdges) {
            throw new IOException("Suspicious retained edge count: " + kept);
        }

        int[] outTargets = new int[kept];
        float[] outWeights = new float[kept];
        int[] cursor = new int[neuronCount];
        System.arraycopy(outOffsets, 0, cursor, 0, neuronCount);

        for (int targetLocal = 0; targetLocal < neuronCount; targetLocal++) {
            int targetGlobal = localToGlobal[targetLocal];
            int start = offsets[targetGlobal];
            int end = offsets[targetGlobal + 1];
            for (int j = start; j < end; j++) {
                int sourceGlobal = sources[j];
                int sourceLocal = globalToLocal[sourceGlobal];
                if (sourceLocal < 0) {
                    continue;
                }
                int sign = table.sign(sourceGlobal);
                if (sign == 0) {
                    continue;
                }
                int count = counts[j];
                float weight = sign * SYNAPSE_WEIGHT_MV * count;
                if (weight > MAX_EDGE_WEIGHT_MV) {
                    weight = MAX_EDGE_WEIGHT_MV;
                } else if (weight < -MAX_EDGE_WEIGHT_MV) {
                    weight = -MAX_EDGE_WEIGHT_MV;
                }
                int position = cursor[sourceLocal]++;
                outTargets[position] = targetLocal;
                outWeights[position] = weight;
            }
        }

        for (int i = 0; i < neuronCount; i++) {
            if (cursor[i] != outOffsets[i + 1]) {
                throw new IOException("Outgoing CSR fill mismatch at neuron " + i);
            }
        }

        if (neuronCount < 1000 || neuronCount > totalNeurons) {
            throw new IOException("Suspicious decimated neuron count: " + neuronCount);
        }
        if (inducedEdges < kept || inducedEdges > totalEdges || droppedZeroSign > inducedEdges) {
            throw new IOException("Inconsistent edge counts: induced=" + inducedEdges
                    + ", kept=" + kept + ", droppedZeroSign=" + droppedZeroSign);
        }

        LOGGER.info("Fly brain decimation: readoutSeeds={}, bfsSelected={}, forcedLc9Lc4={} ({} extra), finalNeurons={}",
                seedCount, bfsSelected, forcedLcCount, forcedExtra, neuronCount);
        LOGGER.info("Fly brain edges: induced={}, kept={}, droppedZeroSign={}",
                inducedEdges, kept, droppedZeroSign);
        LOGGER.info("Fly brain groups: walkL={}, walkR={}, turnL={}, turnR={}, escape={}, mdn={}, "
                        + "LC9L={}, LC9R={}, LC4L={}, LC4R={}, DNa02L={}, DNa02R={}",
                walkLeft.length, walkRight.length, turnLeft.length, turnRight.length,
                escape.length, mdn.length,
                lc9Left.length, lc9Right.length, lc4Left.length, lc4Right.length,
                dna02Left.length, dna02Right.length);

        return new FlyBrainData(
                neuronCount, outOffsets, outTargets, outWeights,
                walkLeft, walkRight, turnLeft, turnRight, escape, mdn,
                lc9Left, lc9Right, lc4Left, lc4Right, dna02Left, dna02Right
        );
    }

    private static int[] collect(NeuronTable table, int[] globalToLocal, Set<String> types, int sideMask) {
        List<Integer> found = new ArrayList<>();
        for (int global = 0; global < table.types.length; global++) {
            int local = globalToLocal[global];
            if (local < 0) {
                continue;
            }
            if (!types.contains(table.types[global])) {
                continue;
            }
            if ((table.sides[global] & sideMask) == 0) {
                continue;
            }
            found.add(local);
        }
        int[] result = new int[found.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = found.get(i);
        }
        return result;
    }

    private static void requireGroup(String name, int[] group) throws IOException {
        if (group.length == 0) {
            throw new IOException("Required fly brain neuron group is empty: " + name);
        }
    }

    private static JsonObject readManifest() throws IOException {
        try (InputStream in = openResource("manifest.json");
             InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(reader);
            if (root == null || !root.isJsonObject()) {
                throw new IOException("Fly brain manifest.json is not a JSON object");
            }
            return root.getAsJsonObject();
        }
    }

    private static JsonObject findArray(JsonObject manifest, String name) throws IOException {
        JsonElement arraysElement = manifest.get("arrays");
        if (arraysElement == null || !arraysElement.isJsonArray()) {
            throw new IOException("Fly brain manifest.json has no arrays list");
        }
        for (JsonElement element : arraysElement.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            JsonElement arrayName = object.get("name");
            if (arrayName != null && name.equals(arrayName.getAsString())) {
                return object;
            }
        }
        throw new IOException("Fly brain manifest.json is missing array: " + name);
    }

    private static int[] readIntArray(JsonObject array, String name) throws IOException {
        int expectedLength = getInt(array, "length");
        if (expectedLength < 0) {
            throw new IOException("Negative length for array " + name + ": " + expectedLength);
        }
        int[] result = new int[expectedLength];
        int position = 0;

        for (JsonElement partElement : getParts(array, name)) {
            if (!partElement.isJsonObject()) {
                throw new IOException("Invalid part entry for array " + name);
            }
            String file = getString(partElement.getAsJsonObject(), "file");
            try (InputStream raw = openResource(file);
                 InputStream gzip = new GZIPInputStream(raw)) {
                byte[] buffer = new byte[1 << 16];
                int leftover = 0;
                while (true) {
                    int read = gzip.read(buffer, leftover, buffer.length - leftover);
                    if (read < 0) {
                        break;
                    }
                    if (read == 0) {
                        continue;
                    }
                    int total = leftover + read;
                    int fullInts = total / 4;
                    if (fullInts > 0) {
                        if (position + fullInts > expectedLength) {
                            throw new IOException("Array " + name + " contains more int32 values than expected "
                                    + expectedLength);
                        }
                        ByteBuffer byteBuffer = ByteBuffer.wrap(buffer, 0, fullInts * 4)
                                .order(ByteOrder.LITTLE_ENDIAN);
                        for (int i = 0; i < fullInts; i++) {
                            result[position++] = byteBuffer.getInt();
                        }
                    }
                    leftover = total - fullInts * 4;
                    if (leftover > 0) {
                        System.arraycopy(buffer, fullInts * 4, buffer, 0, leftover);
                    }
                }
                if (leftover != 0) {
                    throw new IOException("Truncated little-endian int32 stream in " + file);
                }
            }
        }

        if (position != expectedLength) {
            throw new IOException("Array " + name + " length mismatch: read " + position
                    + ", expected " + expectedLength);
        }
        return result;
    }

    private static char[] readCountsArray(JsonObject array, String name) throws IOException {
        int expectedLength = getInt(array, "length");
        if (expectedLength < 0) {
            throw new IOException("Negative length for array " + name + ": " + expectedLength);
        }
        JsonElement[] parts = getParts(array, name);

        long totalBytes = 0L;
        for (JsonElement partElement : parts) {
            if (!partElement.isJsonObject()) {
                throw new IOException("Invalid part entry for array " + name);
            }
            String file = getString(partElement.getAsJsonObject(), "file");
            try (InputStream raw = openResource(file);
                 InputStream gzip = new GZIPInputStream(raw)) {
                byte[] buffer = new byte[1 << 16];
                int read;
                while ((read = gzip.read(buffer)) >= 0) {
                    totalBytes += read;
                }
            }
        }

        int width;
        if (totalBytes == (long) expectedLength * 2L) {
            width = 2;
        } else if (totalBytes == (long) expectedLength * 4L) {
            width = 4;
        } else {
            throw new IOException("Unexpected uncompressed byte length for " + name + ": "
                    + totalBytes + " for " + expectedLength + " values");
        }

        char[] result = new char[expectedLength];
        int position = 0;
        byte[] buffer = new byte[1 << 16];
        int leftover = 0;

        for (JsonElement partElement : parts) {
            String file = getString(partElement.getAsJsonObject(), "file");
            try (InputStream raw = openResource(file);
                 InputStream gzip = new GZIPInputStream(raw)) {
                while (true) {
                    int read = gzip.read(buffer, leftover, buffer.length - leftover);
                    if (read < 0) {
                        break;
                    }
                    if (read == 0) {
                        continue;
                    }
                    int total = leftover + read;
                    int fullValues = total / width;
                    if (fullValues > 0) {
                        if (position + fullValues > expectedLength) {
                            throw new IOException("Array " + name + " contains more values than expected "
                                    + expectedLength);
                        }
                        ByteBuffer byteBuffer = ByteBuffer.wrap(buffer, 0, fullValues * width)
                                .order(ByteOrder.LITTLE_ENDIAN);
                        for (int i = 0; i < fullValues; i++) {
                            int value;
                            if (width == 2) {
                                value = byteBuffer.getShort() & 0xFFFF;
                            } else {
                                value = byteBuffer.getInt();
                                if (value < 0 || value > 0xFFFF) {
                                    throw new IOException("Synapse count out of range at index " + position
                                            + ": " + value);
                                }
                            }
                            result[position++] = (char) value;
                        }
                    }
                    leftover = total - fullValues * width;
                    if (leftover > 0) {
                        System.arraycopy(buffer, fullValues * width, buffer, 0, leftover);
                    }
                }
            }
        }
        if (leftover != 0) {
            throw new IOException("Truncated little-endian counts stream");
        }

        if (position != expectedLength) {
            throw new IOException("Array " + name + " length mismatch: read " + position
                    + ", expected " + expectedLength);
        }
        return result;
    }

    private static JsonElement[] getParts(JsonObject array, String name) throws IOException {
        JsonElement partsElement = array.get("parts");
        if (partsElement == null || !partsElement.isJsonArray()) {
            throw new IOException("Array " + name + " has no parts list");
        }
        var parts = partsElement.getAsJsonArray();
        JsonElement[] result = new JsonElement[parts.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = parts.get(i);
        }
        return result;
    }

    private static NeuronTable readNeurons(String metadataFile, int expectedCount) throws IOException {
        try (InputStream raw = openResource(metadataFile);
             InputStream gzip = new GZIPInputStream(raw);
             InputStreamReader reader = new InputStreamReader(gzip, StandardCharsets.UTF_8);
             JsonReader json = new JsonReader(reader)) {
            String[] types = new String[expectedCount];
            byte[] sides = new byte[expectedCount];
            byte[] signs = new byte[expectedCount];

            json.beginArray();
            int index = 0;
            while (json.hasNext()) {
                if (index >= expectedCount) {
                    throw new IOException("neuron metadata contains more than " + expectedCount + " rows");
                }
                json.beginArray();
                readNullableString(json); // bodyId (unique dataset identifier)
                String type = readNullableString(json);
                readNullableString(json); // superclass
                String side = readNullableString(json);
                readNullableString(json); // consensusNT
                int fastSign = readNullableInt(json);
                json.skipValue(); // somaLocation8nm (array or null)
                json.endArray();

                types[index] = type == null ? "" : type;
                sides[index] = sideByte(side);
                signs[index] = (byte) (fastSign > 0 ? 1 : fastSign < 0 ? -1 : 0);
                index++;
            }
            json.endArray();

            if (index != expectedCount) {
                throw new IOException("neuron metadata row count mismatch: read " + index
                        + ", expected " + expectedCount);
            }
            return new NeuronTable(types, sides, signs);
        }
    }

    private static String readNullableString(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (token == JsonToken.STRING || token == JsonToken.NUMBER) {
            return reader.nextString();
        }
        reader.skipValue();
        return null;
    }

    private static int readNullableInt(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return 0;
        }
        if (token == JsonToken.NUMBER || token == JsonToken.STRING) {
            String value = reader.nextString().trim();
            try {
                double parsed = Double.parseDouble(value);
                return parsed > 0.0 ? 1 : parsed < 0.0 ? -1 : 0;
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        reader.skipValue();
        return 0;
    }

    private static byte sideByte(String side) {
        if (side == null) {
            return SIDE_BOTH;
        }
        String normalized = side.trim();
        if ("L".equalsIgnoreCase(normalized) || "LEFT".equalsIgnoreCase(normalized)) {
            return SIDE_LEFT;
        }
        if ("R".equalsIgnoreCase(normalized) || "RIGHT".equalsIgnoreCase(normalized)) {
            return SIDE_RIGHT;
        }
        // Midline/unlabelled neurons participate on both sides.
        return SIDE_BOTH;
    }

    private static int getInt(JsonObject object, String key) throws IOException {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            throw new IOException("Missing integer field in fly brain data: " + key);
        }
        try {
            return element.getAsInt();
        } catch (RuntimeException e) {
            throw new IOException("Invalid integer field in fly brain data: " + key, e);
        }
    }

    private static String getString(JsonObject object, String key) throws IOException {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            throw new IOException("Missing string field in fly brain data: " + key);
        }
        return element.getAsString();
    }

    private static InputStream openResource(String file) throws IOException {
        InputStream in = FlyBrainData.class.getClassLoader().getResourceAsStream(DATA_DIR + file);
        if (in == null) {
            throw new IOException("Missing fly brain resource: " + DATA_DIR + file);
        }
        return in;
    }

    private static final class NeuronTable {
        final String[] types;
        final byte[] sides;
        final byte[] signs;

        NeuronTable(String[] types, byte[] sides, byte[] signs) {
            this.types = types;
            this.sides = sides;
            this.signs = signs;
        }

        boolean isReadout(int index) {
            return READOUT_TYPES.contains(types[index]);
        }

        boolean isLc9OrLc4(int index) {
            String type = types[index];
            return "LC9".equals(type) || "LC4".equals(type);
        }

        int sign(int index) {
            return signs[index];
        }
    }
}
