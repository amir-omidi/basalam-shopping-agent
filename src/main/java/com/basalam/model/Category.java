package com.basalam.model;

import java.util.List;

public record Category(long id, String title, List<Category> children) {
}
