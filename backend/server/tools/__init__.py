"""Built-in campus assistant tools."""
from server.tools.client import register_client_tools
from server.tools.handbook_tools import register_handbook_tools
from server.tools.registry import ToolContext, ToolRegistry, ToolSpec
from server.tools.shuttle import SHUTTLE_SPEC

__all__ = ["ToolContext", "ToolRegistry", "ToolSpec", "default_registry"]


def default_registry() -> ToolRegistry:
    registry = ToolRegistry()
    register_handbook_tools(registry)
    registry.register(SHUTTLE_SPEC)
    register_client_tools(registry)
    return registry
