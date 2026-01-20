package qilin.core.ucfs;

import qilin.core.PTA;
import qilin.core.pag.AllocNode;
import qilin.core.pag.FieldRefNode;
import qilin.core.pag.PAG;
import qilin.core.pag.ValNode;
import qilin.core.pag.VarNode;
import soot.SootField;
import soot.jimple.spark.pag.SparkField;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Exports a Qilin constraints graph (PAG-derived) into a DOT format compatible with
 * {@code org.ucfs.input.utils.dot.GraphFromDotVisitor}.
 *
 * <p>Vertices are integers. We export:
 * <ul>
 *   <li>start -> v for every variable vertex</li>
 *   <li>assign edges between VarNodes (both directions)</li>
 *   <li>alloc edges between VarNodes and AllocNodes (both directions)</li>
 *   <li>load_f / store_f edges between VarNodes (both directions)</li>
 * </ul>
 */
public final class UcfsConstraintsExporter {
    public static final String LABEL_ASSIGN = "assign";
    public static final String LABEL_ALLOC = "alloc";
    public static final String LABEL_LOAD_PREFIX = "load_";
    public static final String LABEL_STORE_PREFIX = "store_";

    private UcfsConstraintsExporter() {}

    public record ExportResult(
            Path dotPath,
            Path nodeMapPath,
            Path fieldMapPath,
            Map<VarNode, Integer> varToId,
            Map<AllocNode, Integer> heapToId,
            Map<Integer, VarNode> idToVar,
            Map<Integer, AllocNode> idToHeap,
            Map<SparkField, String> fieldToId
    ) {}

    public static ExportResult export(PTA pta, Path dotPath, Path nodeMapPath, Path fieldMapPath) throws IOException {
        Objects.requireNonNull(pta, "pta");
        Objects.requireNonNull(dotPath, "dotPath");
        Objects.requireNonNull(nodeMapPath, "nodeMapPath");
        Objects.requireNonNull(fieldMapPath, "fieldMapPath");

        PAG pag = pta.getPag();

        // 1) Collect fields deterministically.
        Map<SparkField, String> fieldToId = buildFieldIds(pag);

        // 2) Collect nodes (Vars + Heaps) referenced by exported constraints.
        Set<VarNode> vars = new HashSet<>();
        Set<AllocNode> heaps = new HashSet<>();

        // alloc: heap -> var in PAG
        pag.getAlloc().forEach((heap, toVars) -> {
            heaps.add(heap);
            vars.addAll(toVars);
        });

        // assign: VarNode -> VarNode (we will export as "assign" both ways)
        pag.getSimple().forEach((from, tos) -> {
            if (!(from instanceof VarNode fromVar)) {
                return;
            }
            for (ValNode to : tos) {
                if (to instanceof VarNode toVar) {
                    vars.add(fromVar);
                    vars.add(toVar);
                }
            }
        });

        // load: (base.f) -> toVar in PAG
        pag.getLoad().forEach((frn, tos) -> {
            vars.add(frn.getBase());
            vars.addAll(tos);
        });

        // store: fromVar -> (base.f) in PAG (we only have storeInv: (base.f) -> fromVar)
        pag.getStoreInv().forEach((frn, froms) -> {
            vars.add(frn.getBase());
            vars.addAll(froms);
        });

        // 3) Assign integer vertex ids (vars first, then heaps), deterministic by Node number.
        List<VarNode> varList = new ArrayList<>(vars);
        varList.sort(Comparator.comparingInt(VarNode::getNumber));
        List<AllocNode> heapList = new ArrayList<>(heaps);
        heapList.sort(Comparator.comparingInt(AllocNode::getNumber));

        Map<VarNode, Integer> varToId = new HashMap<>(varList.size() * 2);
        Map<AllocNode, Integer> heapToId = new HashMap<>(heapList.size() * 2);
        Map<Integer, VarNode> idToVar = new HashMap<>(varList.size() * 2);
        Map<Integer, AllocNode> idToHeap = new HashMap<>(heapList.size() * 2);
        int nextId = 0;
        for (VarNode v : varList) {
            int id = nextId++;
            varToId.put(v, id);
            idToVar.put(id, v);
        }
        for (AllocNode h : heapList) {
            int id = nextId++;
            heapToId.put(h, id);
            idToHeap.put(id, h);
        }

        Files.createDirectories(dotPath.toAbsolutePath().getParent());
        Files.createDirectories(nodeMapPath.toAbsolutePath().getParent());
        Files.createDirectories(fieldMapPath.toAbsolutePath().getParent());

        writeFieldMap(fieldMapPath, fieldToId);
        writeNodeMap(nodeMapPath, varList, heapList, varToId, heapToId);
        writeDot(dotPath, pag, fieldToId, varList, varToId, heapToId);

        return new ExportResult(dotPath, nodeMapPath, fieldMapPath, varToId, heapToId, idToVar, idToHeap, fieldToId);
    }

    private static void writeFieldMap(Path fieldMapPath, Map<SparkField, String> fieldToId) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(fieldMapPath, StandardCharsets.UTF_8)) {
            out.write("field_id\tfield\n");
            fieldToId.entrySet().stream()
                    .sorted(Map.Entry.comparingByValue())
                    .forEach(e -> {
                        try {
                            out.write(e.getValue());
                            out.write('\t');
                            out.write(fieldKey(e.getKey()));
                            out.write('\n');
                        } catch (IOException ex) {
                            throw new UncheckedIOException(ex);
                        }
                    });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void writeNodeMap(
            Path nodeMapPath,
            List<VarNode> varList,
            List<AllocNode> heapList,
            Map<VarNode, Integer> varToId,
            Map<AllocNode, Integer> heapToId
    ) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(nodeMapPath, StandardCharsets.UTF_8)) {
            out.write("id\tkind\tnode_number\tir\tdebug\n");
            for (VarNode v : varList) {
                Integer id = varToId.get(v);
                out.write(Integer.toString(id));
                out.write("\tvar\t");
                out.write(Integer.toString(v.getNumber()));
                out.write('\t');
                out.write(escapeTsv(Objects.toString(v.getVariable())));
                out.write('\t');
                out.write(escapeTsv(v.toString()));
                out.write('\n');
            }
            for (AllocNode h : heapList) {
                Integer id = heapToId.get(h);
                out.write(Integer.toString(id));
                out.write("\theap\t");
                out.write(Integer.toString(h.getNumber()));
                out.write('\t');
                out.write(escapeTsv(Objects.toString(h.getNewExpr())));
                out.write('\t');
                out.write(escapeTsv(h.toString()));
                out.write('\n');
            }
        }
    }

    private static void writeDot(
            Path dotPath,
            PAG pag,
            Map<SparkField, String> fieldToId,
            List<VarNode> varList,
            Map<VarNode, Integer> varToId,
            Map<AllocNode, Integer> heapToId
    ) throws IOException {
        record EdgeKey(int from, int to, String label) {}

        Set<EdgeKey> edges = new HashSet<>();

        // assign edges (Var <-> Var)
        pag.getSimple().forEach((from, tos) -> {
            if (!(from instanceof VarNode fromVar)) {
                return;
            }
            Integer fromId = varToId.get(fromVar);
            if (fromId == null) {
                return;
            }
            for (ValNode to : tos) {
                if (!(to instanceof VarNode toVar)) {
                    continue;
                }
                Integer toId = varToId.get(toVar);
                if (toId == null) {
                    continue;
                }
                edges.add(new EdgeKey(fromId, toId, LABEL_ASSIGN));
                edges.add(new EdgeKey(toId, fromId, LABEL_ASSIGN));
            }
        });

        // alloc edges (Var <-> Heap) (PAG has Heap -> Var)
        pag.getAlloc().forEach((heap, toVars) -> {
            Integer heapId = heapToId.get(heap);
            if (heapId == null) {
                return;
            }
            for (VarNode v : toVars) {
                Integer varId = varToId.get(v);
                if (varId == null) {
                    continue;
                }
                edges.add(new EdgeKey(varId, heapId, LABEL_ALLOC));
                edges.add(new EdgeKey(heapId, varId, LABEL_ALLOC));
            }
        });

        // load edges: (base.f) -> toVar
        pag.getLoad().forEach((frn, tos) -> {
            VarNode base = frn.getBase();
            Integer baseId = varToId.get(base);
            if (baseId == null) {
                return;
            }
            String fId = fieldToId.get(frn.getField());
            if (fId == null) {
                return;
            }
            String label = LABEL_LOAD_PREFIX + fId;
            for (VarNode toVar : tos) {
                Integer toId = varToId.get(toVar);
                if (toId == null) {
                    continue;
                }
                edges.add(new EdgeKey(toId, baseId, label));
                edges.add(new EdgeKey(baseId, toId, label));
            }
        });

        // store edges: fromVar -> (base.f) but we have storeInv: (base.f) -> fromVar
        pag.getStoreInv().forEach((frn, froms) -> {
            VarNode base = frn.getBase();
            Integer baseId = varToId.get(base);
            if (baseId == null) {
                return;
            }
            String fId = fieldToId.get(frn.getField());
            if (fId == null) {
                return;
            }
            String label = LABEL_STORE_PREFIX + fId;
            for (VarNode fromVar : froms) {
                Integer fromId = varToId.get(fromVar);
                if (fromId == null) {
                    continue;
                }
                edges.add(new EdgeKey(baseId, fromId, label));
                edges.add(new EdgeKey(fromId, baseId, label));
            }
        });

        try (BufferedWriter out = Files.newBufferedWriter(dotPath, StandardCharsets.UTF_8)) {
            out.write("digraph Input {\n");
            for (VarNode v : varList) {
                Integer id = varToId.get(v);
                out.write("    start -> ");
                out.write(Integer.toString(id));
                out.write(";\n");
            }
            List<EdgeKey> sortedEdges = new ArrayList<>(edges);
            sortedEdges.sort(Comparator
                    .comparingInt(EdgeKey::from)
                    .thenComparingInt(EdgeKey::to)
                    .thenComparing(EdgeKey::label));
            for (EdgeKey e : sortedEdges) {
                out.write("    ");
                out.write(Integer.toString(e.from));
                out.write(" -> ");
                out.write(Integer.toString(e.to));
                out.write(" [label = \"");
                out.write(e.label);
                out.write("\"];\n");
            }
            out.write("}\n");
        }
    }

    private static Map<SparkField, String> buildFieldIds(PAG pag) {
        Set<SparkField> fields = new HashSet<>();
        for (FieldRefNode frn : pag.getLoad().keySet()) {
            fields.add(frn.getField());
        }
        for (FieldRefNode frn : pag.getStoreInv().keySet()) {
            fields.add(frn.getField());
        }
        List<SparkField> list = new ArrayList<>(fields);
        list.sort(Comparator.comparing(UcfsConstraintsExporter::fieldKey));
        Map<SparkField, String> fieldToId = new HashMap<>(list.size() * 2);
        for (int i = 0; i < list.size(); i++) {
            fieldToId.put(list.get(i), "f" + i);
        }
        return fieldToId;
    }

    private static String fieldKey(SparkField field) {
        if (field instanceof SootField sf) {
            return sf.getSignature();
        }
        return field.toString();
    }

    private static String escapeTsv(String s) {
        return s.replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }
}

