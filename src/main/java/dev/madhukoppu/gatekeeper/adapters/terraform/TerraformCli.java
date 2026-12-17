package dev.madhukoppu.gatekeeper.adapters.terraform;

import dev.madhukoppu.gatekeeper.application.port.ExecutorPort.ExecutionResult;
import dev.madhukoppu.gatekeeper.application.port.PlanVariables;
import dev.madhukoppu.gatekeeper.application.port.PlannerPort;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the Terraform CLI for the managed workload. Arguments go to ProcessBuilder as a list (no shell), and
 * variable values were validated by PlanVariables, so agent text cannot become a command.
 */
@Component
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "real")
public class TerraformCli implements PlannerPort {

    private static final Logger log = LoggerFactory.getLogger(TerraformCli.class);

    private final String binary;
    private final Path workdir;
    private final Duration planTimeout;
    private final Duration applyTimeout;
    private final TerraformPlanParser parser;
    /** One Terraform process at a time in this JVM; the state lock protects across processes. */
    private final ReentrantLock lock = new ReentrantLock();
    private volatile boolean initialized;

    public TerraformCli(@Value("${gatekeeper.terraform.binary}") String binary,
                        @Value("${gatekeeper.terraform.working-dir}") String workdir,
                        @Value("${gatekeeper.terraform.plan-timeout}") Duration planTimeout,
                        @Value("${gatekeeper.terraform.apply-timeout}") Duration applyTimeout,
                        JsonMapper json) {
        this.binary = binary;
        this.workdir = Path.of(workdir);
        this.planTimeout = planTimeout;
        this.applyTimeout = applyTimeout;
        this.parser = new TerraformPlanParser(json);
    }

    @Override
    public PlanResult plan(PlanVariables vars) {
        lock.lock();
        try {
            ensureInit();
            Path planFile = Files.createTempFile(workdir, "plan-", ".tfplan");
            try {
                List<String> cmd = new ArrayList<>(List.of(binary, "plan", "-input=false", "-lock-timeout=60s",
                        "-no-color", "-out=" + planFile.getFileName()));
                vars.asTfVars().forEach((k, v) -> cmd.add("-var=" + k + "=" + v));
                Result r = run(cmd, planTimeout);
                if (r.exit != 0) {
                    throw new IllegalStateException(classify(r.output));
                }
                Result show = run(List.of(binary, "show", "-json", planFile.getFileName().toString()), planTimeout);
                if (show.exit != 0) {
                    throw new IllegalStateException("terraform show failed: " + tail(show.output));
                }
                return new PlanResult(Files.readAllBytes(planFile), parser.parse(show.output));
            } finally {
                Files.deleteIfExists(planFile);
            }
        } catch (IOException e) {
            throw new IllegalStateException("terraform plan failed: " + e.getMessage(), e);
        } finally {
            lock.unlock();
        }
    }

    /** Applies exactly the stored plan bytes. Terraform itself refuses a plan that has gone stale. */
    public ExecutionResult apply(StoredPlan plan) {
        if (!plan.integrityOk()) {
            return ExecutionResult.failed("hash_mismatch");
        }
        lock.lock();
        try {
            ensureInit();
            Path dir = Files.createDirectories(workdir.resolve(".gatekeeper"));
            Path planFile = dir.resolve(plan.hash() + ".tfplan");
            Files.write(planFile, plan.bytes());
            try {
                Result r = run(List.of(binary, "apply", "-input=false", "-lock-timeout=60s", "-no-color",
                        workdir.relativize(planFile).toString()), applyTimeout);
                return r.exit == 0 ? ExecutionResult.ok(tail(r.output)) : ExecutionResult.failed(classify(r.output));
            } finally {
                Files.deleteIfExists(planFile);
            }
        } catch (IOException e) {
            return ExecutionResult.failed("terraform apply failed: " + e.getMessage());
        } finally {
            lock.unlock();
        }
    }

    /** Once per process: providers may be cached, but the backend (state location) must be initialised. */
    private void ensureInit() throws IOException {
        if (initialized) {
            return;
        }
        Result r = run(List.of(binary, "init", "-input=false", "-lock-timeout=60s", "-no-color"), planTimeout);
        if (r.exit != 0) {
            throw new IllegalStateException("terraform init failed: " + tail(r.output));
        }
        initialized = true;
    }

    static String classify(String output) {
        if (output.contains("Error acquiring the state lock")) {
            return "state_locked: another Terraform run holds the lock; not retried automatically";
        }
        if (output.contains("Saved plan is stale")) {
            return "stale_plan: infrastructure changed since this plan was made; run terraform_plan again";
        }
        return "terraform_error: " + tail(output);
    }

    private Result run(List<String> cmd, Duration timeout) throws IOException {
        log.info("terraform {}", cmd.get(1));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(workdir.toFile()).redirectErrorStream(true);
        pb.environment().put("TF_IN_AUTOMATION", "1");
        pb.environment().put("TF_INPUT", "0");
        Process p = pb.start();
        CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> {
            try {
                return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        });
        try {
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                return new Result(124, "timeout after " + timeout);
            }
            return new Result(p.exitValue(), out.get(10, TimeUnit.SECONDS));
        } catch (Exception e) {
            p.destroyForcibly();
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Result(1, e.toString());
        }
    }

    private static String tail(String s) {
        return s.length() <= 2000 ? s : s.substring(s.length() - 2000);
    }

    private record Result(int exit, String output) {
    }
}
