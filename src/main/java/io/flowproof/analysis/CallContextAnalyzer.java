package io.flowproof.analysis;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** Trích xuất ngữ cảnh cú pháp. Mỗi điều kiện gắn với vị trí nó được đánh giá trong source. */
public final class CallContextAnalyzer {
    public List<AnalysisReport.CallContext> describe(MethodCallExpr call, Path file) {
        return describeNode(call, file);
    }

    public List<AnalysisReport.CallContext> describeNode(Node node, Path file) {
        var path = new ArrayList<Node>();
        for (Node current = node; current != null && !(current instanceof MethodDeclaration);
             current = current.getParentNode().orElse(null)) {
            path.add(current);
        }
        Collections.reverse(path);
        var contexts = new ArrayList<AnalysisReport.CallContext>();
        for (int i = 0; i + 1 < path.size(); i++) {
            Node parent = path.get(i);
            Node child = path.get(i + 1);
            if (parent instanceof BlockStmt block) {
                collectGuards(block, child, file, contexts);
            } else if (parent instanceof IfStmt branch) {
                String arm = child == branch.getThenStmt() ? "then"
                        : child == branch.getElseStmt().orElse(null) ? "else" : "condition";
                add(contexts, "if", "if (" + branch.getCondition() + ") [" + arm + "]", parent, file);
            } else if (parent instanceof LambdaExpr lambda) {
                add(contexts, "callback", callbackDescription(lambda), parent, file);
            } else if (parent instanceof ReturnStmt || parent instanceof ThrowStmt) {
                contexts.add(exitFrame(parent, file));
            } else if (parent instanceof ConditionalExpr ternary) {
                if (child != ternary.getCondition()) {
                    String arm = child == ternary.getThenExpr() ? "then" : "else";
                    add(contexts, "conditional", "ternary (" + ternary.getCondition() + ") [" + arm + "]", parent, file);
                }
            } else if (parent instanceof BinaryExpr binary && child == binary.getRight()) {
                if (binary.getOperator() == BinaryExpr.Operator.AND) {
                    add(contexts, "short-circuit", "RHS of && when (" + binary.getLeft() + ") is true", parent, file);
                } else if (binary.getOperator() == BinaryExpr.Operator.OR) {
                    add(contexts, "short-circuit", "RHS of || when (" + binary.getLeft() + ") is false", parent, file);
                }
            } else if (parent instanceof WhileStmt loop && child == loop.getBody()) {
                add(contexts, "loop", "while (" + loop.getCondition() + ") body", parent, file);
            } else if (parent instanceof ForStmt loop && child == loop.getBody()) {
                add(contexts, "loop", "for (" + loop.getCompare().map(Object::toString).orElse("true") + ") body", parent, file);
            } else if (parent instanceof ForEachStmt loop && child == loop.getBody()) {
                add(contexts, "loop", "for (" + loop.getVariable() + " : " + loop.getIterable() + ") body", parent, file);
            } else if (parent instanceof DoStmt loop && child == loop.getBody()) {
                add(contexts, "loop", "do body; condition checked afterwards: " + loop.getCondition(), parent, file);
            } else if (parent instanceof TryStmt attempt) {
                String section = child == attempt.getTryBlock() ? "try body"
                        : child == attempt.getFinallyBlock().orElse(null) ? "finally" : "try resource/catch region";
                add(contexts, "try", section, parent, file);
            } else if (parent instanceof CatchClause caught) {
                add(contexts, "catch", "catch (" + caught.getParameter() + ")", parent, file);
            } else if (parent instanceof SwitchEntry entry) {
                String labels = entry.getLabels().isEmpty() ? "default" : entry.getLabels().toString();
                add(contexts, "switch", "switch entry " + labels + " (fall-through may apply)", parent, file);
            }
        }
        return List.copyOf(contexts);
    }

    public AnalysisReport.CallContext exitFrame(Node exit, Path file) {
        String kind = exit instanceof ReturnStmt ? "return" : "throw";
        Expression expression = exit instanceof ReturnStmt statement ? statement.getExpression().orElse(null)
                : ((ThrowStmt) exit).getExpression();
        // Biểu thức chứa lời gọi/callback được mở ở node con, tránh lặp nội dung hoặc lộ lại lời gọi đã lọc.
        String description = expression == null ? "return;" : (!expression.findAll(LambdaExpr.class).isEmpty()
                || !expression.findAll(MethodCallExpr.class).isEmpty())
                ? kind + " expression" : kind + " " + expression.toString().replaceAll("\\s+", " ") + ";";
        var begin = exit.getBegin().orElseThrow();
        return new AnalysisReport.CallContext(kind, description, file + ":" + begin.line + ":" + begin.column);
    }

    private void collectGuards(BlockStmt block, Node child, Path file,
                               List<AnalysisReport.CallContext> contexts) {
        for (Statement previous : block.getStatements()) {
            if (previous == child) break;
            if (previous instanceof IfStmt branch) {
                String thenExit = terminalExit(branch.getThenStmt());
                String elseExit = branch.getElseStmt().map(this::terminalExit).orElse(null);
                if (thenExit != null && elseExit != null) {
                    add(contexts, "unreachable", "no normal continuation after if (" + branch.getCondition()
                            + "); both branches end with return/throw", branch, file);
                } else if (thenExit != null) {
                    add(contexts, "guard", "continue via else of if (" + branch.getCondition()
                            + "); then ends with " + thenExit, branch, file);
                } else if (elseExit != null) {
                    add(contexts, "guard", "continue via then of if (" + branch.getCondition()
                            + "); else ends with " + elseExit, branch, file);
                }
            } else if (previous instanceof ReturnStmt || previous instanceof ThrowStmt) {
                add(contexts, "unreachable", "no normal continuation after " + terminalExit(previous), previous, file);
            }
        }
    }

    private String terminalExit(Statement statement) {
        if (statement instanceof ReturnStmt) return "return";
        if (statement instanceof ThrowStmt) return "throw";
        if (statement instanceof BlockStmt block && !block.getStatements().isEmpty()) {
            return terminalExit(block.getStatements().get(block.getStatements().size() - 1));
        }
        if (statement instanceof IfStmt branch && branch.getElseStmt().isPresent()) {
            String left = terminalExit(branch.getThenStmt());
            String right = terminalExit(branch.getElseStmt().orElseThrow());
            if (left != null && right != null) return left.equals(right) ? left : "return/throw";
        }
        // Không suy ra guard qua loop, try/catch/finally hoặc callback có thể trả về bình thường.
        return null;
    }

    private String callbackDescription(LambdaExpr lambda) {
        String parameters = lambda.getParameters().stream().map(p -> p.getNameAsString())
                .collect(Collectors.joining(", "));
        Node argument = lambda;
        while (argument.getParentNode().orElse(null) instanceof EnclosedExpr
                || argument.getParentNode().orElse(null) instanceof CastExpr) {
            argument = argument.getParentNode().orElseThrow();
        }
        if (argument.getParentNode().orElse(null) instanceof MethodCallExpr owner) {
            for (int i = 0; i < owner.getArguments().size(); i++) {
                if (owner.getArgument(i) == argument) {
                    return "callback " + owner.getNameAsString() + "(" + parameters + "), argument " + (i + 1);
                }
            }
        }
        return "lambda (" + parameters + "), invocation unknown";
    }

    private void add(List<AnalysisReport.CallContext> contexts, String kind, String description, Node node, Path file) {
        var begin = node.getBegin().orElseThrow();
        contexts.add(new AnalysisReport.CallContext(kind, description, file + ":" + begin.line + ":" + begin.column));
    }
}
