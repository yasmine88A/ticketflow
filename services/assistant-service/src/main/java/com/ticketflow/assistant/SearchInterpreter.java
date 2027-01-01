package com.ticketflow.assistant;

import java.util.Optional;

interface SearchInterpreter {
    Optional<SearchIntent> propose(String question);
}
