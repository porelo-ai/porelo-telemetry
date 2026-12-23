package org.fuin.porelo.telemetry;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import org.fuin.porelo.contracts.base.Contract;
import org.fuin.porelo.contracts.base.WireRecord;
import org.fuin.porelo.contracts.http.Allowed;
import org.fuin.porelo.contracts.http.Answers;
import org.fuin.porelo.contracts.http.Call;
import org.fuin.porelo.contracts.http.Caller;
import org.fuin.porelo.contracts.http.ContractOperation;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.contracts.http.Handler;
import org.fuin.porelo.contracts.http.TraceContext;
import org.jspecify.annotations.Nullable;

/** One contract with one call, without a server. */
final class Contracts {

    static final ContractOperation LIST =
            new ContractOperation() {
                @Override
                public String contract() {
                    return "org.example.Tasks";
                }

                @Override
                public String call() {
                    return "List";
                }

                @Override
                public String function() {
                    return "";
                }

                @Override
                public boolean streams() {
                    return false;
                }

                @Override
                public Set<String> members() {
                    return Set.of();
                }
            };

    private Contracts() {}

    static ContractRoutes routes(final Handler handler) {
        return new Routes(
                new ContractRoutes.Route(
                        LIST,
                        Allowed.OWNER,
                        false,
                        reader -> {
                            throw new UnsupportedOperationException();
                        },
                        handler));
    }

    /** Asks the one call, with the trace its caller sent. */
    static void ask(final ContractRoutes routes, final @Nullable TraceContext trace)
            throws Exception {
        routes.route("List").orElseThrow().handler().handle(new Asked(trace), new Unread());
    }

    private record Routes(Route only) implements ContractRoutes {

        @Override
        public Contract contract() {
            return new Contract("tasks", LIST.contract(), 1, 0, List.of());
        }

        @Override
        public Collection<Route> routes() {
            return List.of(only);
        }

        @Override
        public Optional<Route> route(final String call) {
            return call.equals(only.operation().call()) ? Optional.of(only) : Optional.empty();
        }

        @Override
        public ContractRoutes wrapped(final BiFunction<Route, Handler, Handler> around) {
            return new Routes(
                    new Route(
                            only.operation(),
                            only.allowed(),
                            only.endsWithItsCaller(),
                            only.reader(),
                            around.apply(only, only.handler())));
        }
    }

    private record Asked(@Nullable TraceContext trace) implements Call<WireRecord> {

        @Override
        public Caller caller() {
            throw new UnsupportedOperationException();
        }

        @Override
        public WireRecord request() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<String> sent() {
            return Set.of();
        }

        @Override
        public @Nullable String text(final String member) {
            return null;
        }

        @Override
        public List<String> unknown() {
            return List.of();
        }

        @Override
        public Call<WireRecord> with(final WireRecord request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <Q extends WireRecord> Call<Q> as(final Class<Q> type) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void afterAnswer(final Runnable action) {}
    }

    private static final class Unread implements Answers<WireRecord> {

        @Override
        public boolean streaming() {
            return false;
        }

        @Override
        public void more(final WireRecord answer) {}

        @Override
        public void last(final WireRecord answer) {}

        @Override
        public boolean open() {
            return true;
        }
    }
}
