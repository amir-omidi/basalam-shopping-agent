# Basalam Shopping Agent

An AI-powered shopping agent designed to understand natural-language product requests, search Basalam's marketplace, and recommend the most relevant products.

![Project Demo](docs/images/demo.gif)

## Project Background

Developed as a solution to the technical challenge presented by **Basalam at the Sharif University of Technology Job Fair 2026**.


The challenge was to build an intelligent shopping agent capable of understanding user requirements, discovering suitable products, and supporting the shopping process.

## Implementation

The agent integrates the official Basalam API with an LLM through an iterative search-and-evaluation loop.

![System Architecture](docs/images/architecture.png)

It translates user requests into structured search queries, evaluates retrieved results, performs additional searches when necessary, and progressively refines the candidate set to identify the best matches.

In addition to product discovery, Basalam's purchase workflow was investigated through reverse engineering of the website's JavaScript bundles. This included identifying internal endpoints and reconstructing request structures related to basket operations, order and invoice creation, and payment. This research provides the foundation for a purchase-workflow MVP.



## Tech Stack

- **Backend:** Java 17, Maven, JDK HTTP Server
- **Frontend:** React, TypeScript, Vite
- **Serialization:** Jackson
- **AI Integration:** LLM API
- **Marketplace Integration:** Official Basalam API

## Getting Started

### Prerequisites

- Java 17 or later
- Maven
- Node.js and npm

### Configuration

Create a `.env` file and configure the required API credentials.

- **Basalam API:** Obtain an API access token from the [official Basalam Developer Portal](https://developers.basalam.com/).
- **LLM API:** Obtain an API key from an LLM service provider that offers API access.

Keep your API keys private and never commit your `.env` file to the repository.

### Run the Backend

From the backend project directory:

```bash
mvn exec:java
```

### Run the Frontend

From the frontend project directory:

```bash
npm install
npm run dev
```

## Evaluation Environment

The experiments and evaluations conducted during development were performed using **GLM-5.3** as the LLM.

## Documentation

Detailed architecture, implementation decisions, API research, and technical findings are available in [`document.md`](document.md).

## Contact

**Amirhossein Omidi**  
Email: 65mirhossein@gmail.com