package app.fresence.client.contract

import app.fresence.model.Agent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContractCoverageTest {
    private val capabilities: List<Class<*>> = Agent::class.java.interfaces.toList()

    private val contracts: Map<Class<*>, Class<*>?> = capabilities.associateWith { capability ->
        runCatching { Class.forName("${javaClass.packageName}.${capability.simpleName}Contract") }.getOrNull()
    }

    private val exceptions: Map<String, String> = emptyMap()

    private fun members(capability: Class<*>): Set<String> = capability.declaredMethods.filterNot { it.isSynthetic }.map(::memberName).toSet()

    private fun covered(contract: Class<*>): Set<String> =
        contract.declaredMethods.mapNotNull { it.getAnnotation(Covers::class.java) }.flatMap { it.members.toList() }.toSet()

    @Test
    fun theAgentExtendsCapabilities() {
        assertTrue(capabilities.size >= 12, "capabilities found through Agent: ${capabilities.map { it.simpleName }}")
    }

    @Test
    fun everyCapabilityMemberHasAContractCase() {
        val missing = contracts.flatMap { (capability, contract) ->
            val covered = contract?.let(::covered).orEmpty()
            (members(capability) - covered).map { "${capability.simpleName}.$it" }
        }.filterNot { it in exceptions }

        assertTrue(missing.isEmpty(), "members without a contract case: $missing")
    }

    @Test
    fun everyCapabilityHasAContract() {
        val without = contracts.filterValues { it == null || !ContractBase::class.java.isAssignableFrom(it) }.keys.map { it.simpleName }

        assertEquals(emptyList(), without, "capabilities without a ContractBase subclass named <Capability>Contract")
    }

    @Test
    fun noCaseCoversAMemberTheCapabilityDoesNotHave() {
        val allMembers = capabilities.flatMap(::members).toSet()
        val stray = contracts.flatMap { (capability, contract) ->
            (contract?.let(::covered).orEmpty() - members(capability) - allMembers).map { "${contract?.simpleName}: $it" }
        }

        assertTrue(stray.isEmpty(), "cases cover unknown members: $stray")
    }

    @Test
    fun everyExceptionNamesAMemberThatExists() {
        val known = capabilities.flatMap { c -> members(c).map { "${c.simpleName}.$it" } }.toSet()

        assertTrue(exceptions.keys.all { it in known }, "exceptions for unknown members: ${exceptions.keys - known}")
    }
}
